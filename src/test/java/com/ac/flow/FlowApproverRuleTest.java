package com.ac.flow;

import com.ac.common.directory.UserRef;
import com.ac.common.security.TokenService;
import com.ac.common.util.JsonUtils;
import com.ac.common.web.BizException;
import com.ac.flow.engine.ApproverResolver;
import com.ac.flow.engine.ApproverRule;
import com.ac.flow.instance.entity.FlowInstance;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * 审批人规则契约测试（真实 Spring 上下文 + 真实 H2 + data.sql 种子数据）：
 * 覆盖 LEADER_LEVEL / DEPT_MEMBER / FORM_FIELD / SELF_SELECT 四种规则的解析结果与错误码，
 * 并用一条 SELF_SELECT 流程跑通「POST /instances 的 approverSelections」端到端链路。
 *
 * <p>种子数据事实（src/main/resources/db/h2/data.sql）：</p>
 * <ul>
 *   <li>集团总部 dept=1：admin 1001（无上级）；技术部 dept=2：张雷 1002（leader=1001）、王芳 1004（leader=1002）；
 *       人事部 dept=3：李娜 1003（leader=1001）、赵敏 1005（leader=1003）；</li>
 *   <li>因此张雷上溯 1 级=admin、2 级=断链（→ BR-08 兜底 admin）；王芳上溯 1 级=张雷、2 级=admin；
 *       赵敏上溯 1 级=李娜、2 级=admin。</li>
 * </ul>
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:ac_approver_rule_test;MODE=MySQL;DATABASE_TO_UPPER=FALSE;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver"
})
@AutoConfigureMockMvc
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
public class FlowApproverRuleTest {

    private static final long ADMIN = 1001L;
    private static final long ZHANG_LEI = 1002L;
    private static final long LI_NA = 1003L;
    private static final long WANG_FANG = 1004L;
    private static final long ZHAO_MIN = 1005L;

    @Autowired
    private ApproverResolver approverResolver;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private TokenService tokenService;

    /* ==================== LEADER_LEVEL：向上第 N 级主管 ==================== */

    /** LEADER_LEVEL=1：直属上级（王芳 leader=张雷）。 */
    @Test
    @Order(1)
    public void leaderLevelOneReturnsDirectLeader() {
        assertIds(resolve(rule("LEADER_LEVEL", "1"), instance(WANG_FANG, 2L)), ZHANG_LEI);
    }

    /** LEADER_LEVEL=2：王芳 → 张雷 → admin（1001）。 */
    @Test
    @Order(2)
    public void leaderLevelTwoWalksTwoLeaderSteps() {
        assertIds(resolve(rule("LEADER_LEVEL", "2"), instance(WANG_FANG, 2L)), ADMIN);
        assertIds(resolve(rule("LEADER_LEVEL", "1"), instance(ZHAO_MIN, 3L)), LI_NA);
        assertIds(resolve(rule("LEADER_LEVEL", "2"), instance(ZHAO_MIN, 3L)), ADMIN);
    }

    /** 链路断开（张雷 leader=admin，admin 无上级）：LEADER_LEVEL=2 解析为空 → BR-08 兜底（上溯/兜底 admin）并打 WARN。 */
    @Test
    @Order(3)
    public void leaderLevelWithoutUpperLeaderFallsBackByBr08() {
        assertIds(resolve(rule("LEADER_LEVEL", "2"), instance(ZHANG_LEI, 2L)), ADMIN);
        assertIds(resolve(rule("LEADER_LEVEL", "5"), instance(ZHANG_LEI, 2L)), ADMIN);
    }

    /** LEADER_LEVEL 层级值非法（运行期防御，发布期已由 61008 拦掉）。 */
    @Test
    @Order(4)
    public void leaderLevelInvalidValueThrows61006() {
        assertBizError(61006, "LEADER_LEVEL 层级值非法",
                () -> resolve(rule("LEADER_LEVEL", "9"), instance(WANG_FANG, 2L)));
    }

    /* ==================== DEPT_MEMBER：本部门全部启用用户（剔除发起人） ==================== */

    /** 技术部 2 人：王芳发起 → 只剩张雷。 */
    @Test
    @Order(5)
    public void deptMemberExcludesInitiator() {
        assertIds(resolve(rule("DEPT_MEMBER", "2"), instance(WANG_FANG, 2L)), ZHANG_LEI);
        assertIds(resolve(rule("DEPT_MEMBER", "2"), instance(ZHANG_LEI, 2L)), WANG_FANG);
    }

    /** 人事部 2 人：张雷发起（非本部门）→ 李娜 + 赵敏全收。 */
    @Test
    @Order(6)
    public void deptMemberReturnsEveryEnabledUserOfDept() {
        assertIds(resolve(rule("DEPT_MEMBER", "3"), instance(ZHANG_LEI, 2L)), LI_NA, ZHAO_MIN);
    }

    /** 口径固定为「仅本部门、不含子部门」：集团总部 dept=1 只有 admin，技术部/人事部的人不会因父子关系被收进来。 */
    @Test
    @Order(7)
    public void deptMemberDoesNotRecurseIntoSubDepartments() {
        assertIds(resolve(rule("DEPT_MEMBER", "1"), instance(ZHANG_LEI, 2L)), ADMIN);
    }

    /* ==================== FORM_FIELD：按姓名文本匹配 ==================== */

    /** 单人名：form_data.approver="李娜" → 1003。 */
    @Test
    @Order(8)
    public void formFieldMatchesSingleName() {
        assertIds(resolve(rule("FORM_FIELD", "approver"), instance(ZHANG_LEI, 2L,
                "{\"approver\":\"李娜\"}", null)), LI_NA);
    }

    /** 逗号分隔多人：可同时解析出李娜与赵敏；与发起人同名者按 BR-08 剔除自审。 */
    @Test
    @Order(9)
    public void formFieldMatchesCommaSeparatedNames() {
        assertIds(resolve(rule("FORM_FIELD", "approver"), instance(ZHANG_LEI, 2L,
                "{\"approver\":\"李娜,赵敏\"}", null)), LI_NA, ZHAO_MIN);
        assertIds(resolve(rule("FORM_FIELD", "approver"), instance(ZHANG_LEI, 2L,
                "{\"approver\":\"李娜，张雷\"}", null)), LI_NA);
    }

    /** 姓名匹配不到任何人 → 61006，msg 必须指出字段与值（不走上溯兜底）。 */
    @Test
    @Order(10)
    public void formFieldUnknownNameThrows61006WithFieldAndValue() {
        BizException e = assertBizError(61006, "approver",
                () -> resolve(rule("FORM_FIELD", "approver"), instance(ZHANG_LEI, 2L,
                        "{\"approver\":\"张三\"}", null)));
        assertTrue(e.getMessage().contains("张三"), "msg 必须带上未匹配上的值，实际：" + e.getMessage());
        assertTrue(e.getMessage().contains("未匹配到任何启用用户"), "msg 必须说明未匹配，实际：" + e.getMessage());
    }

    /** 字段值缺失 → 61006，msg 指出字段。 */
    @Test
    @Order(11)
    public void formFieldBlankValueThrows61006() {
        assertBizError(61006, "approver",
                () -> resolve(rule("FORM_FIELD", "approver"), instance(ZHANG_LEI, 2L, "{}", null)));
    }

    /* ==================== SELF_SELECT：发起时选人 ==================== */

    /** 候选为空 = 全部启用用户，取发起时 approverSelections[nodeCode]。 */
    @Test
    @Order(12)
    public void selfSelectUsesSubmissionSelection() {
        assertIds(resolve(rule("SELF_SELECT"), instance(ZHANG_LEI, 2L, "{}",
                "{\"n_approval\":[\"1004\"]}")), WANG_FANG);
    }

    /** 候选范围限制：values=[1003,1005]，发起时选 1005 → 只剩赵敏。 */
    @Test
    @Order(13)
    public void selfSelectRestrictsToCandidateList() {
        assertIds(resolve(rule("SELF_SELECT", "1003", "1005"), instance(ZHANG_LEI, 2L, "{}",
                "{\"n_approval\":[\"1005\"]}")), ZHAO_MIN);
    }

    /** 发起时未选择 → 61010（新增错误码，msg 说明「发起时未选择审批人」），不默默兜底成 admin。 */
    @Test
    @Order(14)
    public void selfSelectWithNoSelectionThrows61010() {
        assertBizError(61010, "发起时未选择审批人",
                () -> resolve(rule("SELF_SELECT"), instance(ZHANG_LEI, 2L, "{}", null)));
        assertBizError(61010, "发起时未选择审批人",
                () -> resolve(rule("SELF_SELECT"), instance(ZHANG_LEI, 2L, "{}", "{\"n_approval\":[]}")));
    }

    /** 选择不在候选范围 → 61006。 */
    @Test
    @Order(15)
    public void selfSelectOutsideCandidatesThrows61006() {
        assertBizError(61006, "候选范围",
                () -> resolve(rule("SELF_SELECT", "1003", "1005"), instance(ZHANG_LEI, 2L, "{}",
                        "{\"n_approval\":[\"1002\"]}")));
    }

    /* ==================== SELF_SELECT 端到端：POST /instances 的 approverSelections ==================== */

    /**
     * 端到端：新建并发布一条 SELF_SELECT 流程 → 发起时带 approverSelections → 详情 currentTasks 的处理人
     * 就是发起人自选的人；不带 approverSelections → 61010（窗口内整体回滚，实例不落地）。
     */
    @Test
    @Order(20)
    public void selfSelectEndToEndSubmitCreatesSelectedTask() throws Exception {
        Map<String, Object> flowReq = new LinkedHashMap<String, Object>();
        flowReq.put("flowCode", "self_select_flow");
        flowReq.put("flowName", "自选审批人流程");
        flowReq.put("category", "人事");
        flowReq.put("formCode", "leave_form");
        flowReq.put("nodeJson", selfSelectDsl());
        flowReq.put("allowWithdraw", Integer.valueOf(1));
        Map<String, Object> created = body(mockMvc.perform(post("/api/v1/flows")
                .header("Authorization", token(ADMIN))
                .contentType(MediaType.APPLICATION_JSON)
                .content(JsonUtils.toJson(flowReq))).andReturn());
        assertEquals(0, code(created), "创建流程应成功：" + created);
        String flowId = String.valueOf(data(created).get("id"));
        assertNotNull(flowId);

        Map<String, Object> published = body(mockMvc.perform(post("/api/v1/flows/" + flowId + "/publish")
                .header("Authorization", token(ADMIN))).andReturn());
        assertEquals(0, code(published), "发布含 SELF_SELECT 节点的流程必须成功（白名单已放开）：" + published);

        String title = "自选审批人-" + System.nanoTime();
        Map<String, Object> submitted = submit(title, Arrays.asList(Long.valueOf(WANG_FANG)));
        assertEquals(0, code(submitted), "带 approverSelections 发起应成功：" + submitted);
        String instanceId = String.valueOf(data(submitted).get("instanceId"));

        Map<String, Object> detail = detail(ADMIN, instanceId);
        List<Map<String, Object>> tasks = currentTasks(detail);
        assertEquals(1, tasks.size(), "SELF_SELECT 节点应只生成发起人选的那 1 条任务");
        assertEquals(String.valueOf(WANG_FANG), String.valueOf(tasks.get(0).get("assigneeId")),
                "处理人必须是发起时 approverSelections 选中的 1004 王芳");
        assertEquals("n_pick", tasks.get(0).get("nodeCode"));
        assertEquals("NORMAL", tasks.get(0).get("sourceType"));

        Map<String, Object> missing = submit("未选人-" + System.nanoTime(), null);
        assertEquals(61010, code(missing), "不带 approverSelections 必须 61010：" + missing);
        assertTrue(String.valueOf(missing.get("msg")).contains("发起时未选择审批人"),
                "msg 必须说明发起时未选择审批人，实际：" + missing.get("msg"));
    }

    /* ==================== 测试辅助 ==================== */

    private List<UserRef> resolve(ApproverRule rule, FlowInstance instance) {
        return approverResolver.resolve(rule, instance, "n_approval");
    }

    private ApproverRule rule(String ruleType, String... values) {
        ApproverRule rule = new ApproverRule();
        rule.setRuleType(ruleType);
        rule.setValues(new ArrayList<String>(Arrays.asList(values)));
        return rule;
    }

    private FlowInstance instance(long initiatorId, long deptId) {
        return instance(initiatorId, deptId, "{}", null);
    }

    private FlowInstance instance(long initiatorId, long deptId, String formDataJson, String selectionsJson) {
        FlowInstance instance = new FlowInstance();
        instance.setId(9L);
        instance.setInstanceNo("AP20261215000001");
        instance.setStatus(Integer.valueOf(1));
        instance.setInitiatorId(Long.valueOf(initiatorId));
        instance.setDeptId(Long.valueOf(deptId));
        instance.setFormDataJson(formDataJson);
        instance.setApproverSelectionsJson(selectionsJson);
        return instance;
    }

    private void assertIds(List<UserRef> users, long... expected) {
        assertNotNull(users, "解析结果不能为 null");
        List<Long> actual = new ArrayList<Long>();
        for (UserRef user : users) {
            actual.add(user.getId());
        }
        List<Long> want = new ArrayList<Long>();
        for (long id : expected) {
            want.add(Long.valueOf(id));
        }
        assertEquals(want, actual, "解析结果与预期不一致，实际=" + actual);
    }

    private BizException assertBizError(int expectedCode, String msgPart, Runnable action) {
        BizException error = assertThrows(BizException.class, () -> action.run());
        assertEquals(expectedCode, error.getCode(), "错误码不符，实际：" + error.getCode() + " msg=" + error.getMessage());
        assertTrue(error.getMessage().contains(msgPart),
                "msg 应包含「" + msgPart + "」，实际：" + error.getMessage());
        return error;
    }

    /** SELF_SELECT 流程 DSL：start → n_pick(SELF_SELECT) → end。 */
    private static String selfSelectDsl() {
        return "{\"flowCode\":\"self_select_flow\",\"startNode\":\"n_start\",\"nodes\":["
                + "{\"nodeCode\":\"n_start\",\"nodeType\":\"start\",\"nodeName\":\"开始\"},"
                + "{\"nodeCode\":\"n_pick\",\"nodeType\":\"approval\",\"nodeName\":\"自选审批人\","
                + "\"approverRule\":{\"ruleType\":\"SELF_SELECT\",\"values\":[]},\"signMode\":\"ANY\"},"
                + "{\"nodeCode\":\"n_end\",\"nodeType\":\"end\",\"nodeName\":\"结束\"}],"
                + "\"edges\":["
                + "{\"edgeType\":\"normal\",\"from\":\"n_start\",\"to\":\"n_pick\",\"priority\":1},"
                + "{\"edgeType\":\"normal\",\"from\":\"n_pick\",\"to\":\"n_end\",\"priority\":1}]}";
    }

    private Map<String, Object> submit(String title, List<Long> selections) throws Exception {
        Map<String, Object> formData = new LinkedHashMap<String, Object>();
        formData.put("leaveType", "annual");
        formData.put("startDate", "2026-12-15");
        formData.put("endDate", "2026-12-16");
        formData.put("days", Integer.valueOf(2));
        formData.put("reason", "SELF_SELECT 端到端用例");
        Map<String, Object> req = new LinkedHashMap<String, Object>();
        req.put("flowCode", "self_select_flow");
        req.put("title", title);
        req.put("formData", formData);
        if (selections != null && !selections.isEmpty()) {
            Map<String, List<String>> selectionsMap = new LinkedHashMap<String, List<String>>();
            List<String> ids = new ArrayList<String>();
            for (Long id : selections) {
                ids.add(String.valueOf(id));
            }
            selectionsMap.put("n_pick", ids);
            req.put("approverSelections", selectionsMap);
        }
        return body(mockMvc.perform(post("/api/v1/instances")
                .header("Authorization", token(ADMIN))
                .contentType(MediaType.APPLICATION_JSON)
                .content(JsonUtils.toJson(req))).andReturn());
    }

    private Map<String, Object> detail(long userId, String instanceId) throws Exception {
        Map<String, Object> resp = body(mockMvc.perform(get("/api/v1/instances/" + instanceId)
                .header("Authorization", token(userId))).andReturn());
        assertEquals(0, code(resp), "详情应成功：" + resp);
        return data(resp);
    }

    private String token(long userId) {
        String username;
        if (userId == ADMIN) {
            username = "admin";
        } else if (userId == ZHANG_LEI) {
            username = "zhang.lei";
        } else if (userId == LI_NA) {
            username = "li.na";
        } else if (userId == WANG_FANG) {
            username = "wang.fang";
        } else {
            username = "zhao.min";
        }
        return "Bearer " + tokenService.issue(Long.valueOf(userId), username);
    }

    private Map<String, Object> body(MvcResult result) throws Exception {
        return JsonUtils.parseMap(result.getResponse().getContentAsString());
    }

    private int code(Map<String, Object> resp) {
        return ((Number) resp.get("code")).intValue();
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> data(Map<String, Object> resp) {
        return (Map<String, Object>) resp.get("data");
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> currentTasks(Map<String, Object> detail) {
        return (List<Map<String, Object>>) detail.get("currentTasks");
    }
}
