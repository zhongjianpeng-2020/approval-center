package com.ac.flow;

import com.ac.common.security.TokenService;
import com.ac.common.util.JsonUtils;
import com.ac.flow.cc.entity.FlowCc;
import com.ac.flow.cc.mapper.FlowCcMapper;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * 需求 4.7「发起人可在提交时手动追加抄送人」契约测试（真实 Spring 上下文 + 真实 H2 + 真实鉴权拦截器，全部走 HTTP）。
 *
 * <p>覆盖：</p>
 * 1) POST /api/v1/instances 传 ccUsers=[1005] 后：实例详情 ccUsers 含 1005（userName=赵敏、readFlag=0）、
 *    /cc/my 里能看到该单（nodeName=发起人抄送）、且不产生任何审批任务（被抄送人待办仍为 0）；
 * 2) 非法 userId（不存在 9999 / 非数字 abc / 超过 20 人）→ 40001 并指明是哪个 id，且不落任何实例；
 * 3) 不传 ccUsers → 一条 flow_cc 都不写，详情 ccUsers 为空、被抄送人 /cc/my 看不到；
 * 4) 带 Idempotency-Key 重复提交 → 返回同一实例，且「发起人抄送」不产生重复记录（幂等）。
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:ac_initiator_cc_test;MODE=MySQL;DATABASE_TO_UPPER=FALSE;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver"
})
@AutoConfigureMockMvc
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class FlowInitiatorCcTest {

    private static final long ADMIN = 1001L;
    private static final long ZHANG_LEI = 1002L;
    private static final long LI_NA = 1003L;
    private static final long WANG_FANG = 1004L;
    private static final long ZHAO_MIN = 1005L;

    /** 与 CcService.NODE_CODE_INITIATOR / NODE_NAME_INITIATOR 逐字一致。 */
    private static final String INITIATOR_CC_NODE_CODE = "initiator_cc";
    private static final String INITIATOR_CC_NODE_NAME = "发起人抄送";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private TokenService tokenService;

    @Autowired
    private FlowCcMapper flowCcMapper;

    /** 王芳发起请假并手动追加赵敏为抄送人：详情 ccUsers 含赵敏，/cc/my 可见，且不产生审批任务。 */
    @Test
    @Order(1)
    void submitWithCcUsersAppearsInDetailAndMyCcWithoutTasks() throws Exception {
        String title = "发起人追加抄送-" + System.nanoTime();
        Map<String, Object> req = leaveRequest(title, "请假事由：追加抄送验收");
        req.put("ccUsers", single("1005"));

        Map<String, Object> resp = submit(WANG_FANG, req, null);
        assertEquals(0, code(resp), "传 ccUsers 发起应成功：" + resp);
        String instanceId = String.valueOf(data(resp).get("instanceId"));
        assertNotNull(instanceId);

        // 1) 实例详情 ccUsers 自动带上「发起人抄送」记录，且 userName 已补齐
        Map<String, Object> detail = detail(WANG_FANG, instanceId);
        List<Map<String, Object>> ccUsers = ccUsers(detail);
        assertEquals(1, ccUsers.size(), "详情 ccUsers 应只有手动追加的 1 人：" + detail);
        Map<String, Object> cc = ccUsers.get(0);
        assertEquals("1005", String.valueOf(cc.get("userId")));
        assertEquals("赵敏", cc.get("userName"), "ccUsers 必须补齐 userName");
        assertEquals(0, ((Number) cc.get("readFlag")).intValue(), "新抄送必须未读");
        assertNotNull(cc.get("createTime"), "抄送记录必须有创建时间");

        // 2) 被抄送人能在「我的抄送」看到，节点名是发起人抄送
        Map<String, Object> myCc = myCc(ZHAO_MIN, title);
        assertEquals(1L, ((Number) myCc.get("total")).longValue(), "赵敏应在 /cc/my 看到该单：" + myCc);
        Map<String, Object> item = list(myCc).get(0);
        assertEquals(instanceId, String.valueOf(item.get("instanceId")));
        assertEquals(INITIATOR_CC_NODE_NAME, item.get("nodeName"));
        assertEquals(title, item.get("title"));
        assertEquals(0, ((Number) item.get("readFlag")).intValue());

        // 3) 抄送不产生任务：被抄送人待办为 0，流程待办只有直属主管张雷 1 条
        assertEquals(0L, ((Number) todo(ZHAO_MIN, title).get("total")).longValue(), "抄送不得产生待办");
        List<Map<String, Object>> tasks = currentTasks(detail);
        assertEquals(1, tasks.size(), "发起后只应有一条直属主管待办：" + tasks);
        assertEquals("1002", String.valueOf(tasks.get(0).get("assigneeId")));
    }

    /** 非法 userId → 40001 并指明是哪个 id，且请求失败时一条实例/抄送记录都不落。 */
    @Test
    @Order(2)
    void illegalCcUsersAreRejectedWithCodeAndId() throws Exception {
        String title = "非法抄送人-" + System.nanoTime();

        Map<String, Object> req = leaveRequest(title, "请假事由：非法抄送人");
        req.put("ccUsers", single("9999"));
        Map<String, Object> resp = submit(WANG_FANG, req, null);
        assertEquals(40001, code(resp), "不存在/已删除用户必须 40001：" + resp);
        assertTrue(String.valueOf(msg(resp)).contains("9999"), "40001 的 msg 必须指明是哪个 id："
                + msg(resp));

        Map<String, Object> nonNumeric = leaveRequest(title, "请假事由：非法抄送人2");
        nonNumeric.put("ccUsers", single("abc"));
        Map<String, Object> bad = submit(WANG_FANG, nonNumeric, null);
        assertEquals(40001, code(bad), "非数字 id 必须 40001：" + bad);
        assertTrue(String.valueOf(msg(bad)).contains("abc"), "msg 必须指明非法 id：" + msg(bad));

        // 超过 20 人
        List<String> tooMany = new ArrayList<String>();
        for (int i = 0; i < 21; i++) {
            tooMany.add("1005");
        }
        Map<String, Object> over = leaveRequest(title, "请假事由：超过人数上限");
        over.put("ccUsers", tooMany);
        Map<String, Object> overResp = submit(WANG_FANG, over, null);
        assertEquals(40001, code(overResp), "超过 20 人必须 40001：" + overResp);
        assertTrue(String.valueOf(msg(overResp)).contains("20"), "msg 应说明最多 20 人：" + msg(overResp));

        // 三次失败都不应留下任何实例（被抄送人 /cc/my 与我的申请都查不到）
        assertEquals(0L, ((Number) myCc(ZHAO_MIN, title).get("total")).longValue(), "失败请求不得写抄送记录");
        assertEquals(0L, ((Number) mine(WANG_FANG, title).get("total")).longValue(), "失败请求不得创建实例");
    }

    /** 不传 ccUsers（或不传 / 空数组）→ 不产生任何抄送记录。 */
    @Test
    @Order(3)
    void absentCcUsersProducesNoCcRecords() throws Exception {
        String title = "不追加抄送-" + System.nanoTime();
        Map<String, Object> resp = submit(WANG_FANG, leaveRequest(title, "请假事由：不追加抄送"), null);
        assertEquals(0, code(resp), "不传 ccUsers 发起应成功：" + resp);
        String instanceId = String.valueOf(data(resp).get("instanceId"));

        Map<String, Object> detail = detail(WANG_FANG, instanceId);
        assertEquals(0, ccUsers(detail).size(), "不传 ccUsers 时详情 ccUsers 必须为空：" + detail);
        assertEquals(0L, ((Number) myCc(ZHAO_MIN, title).get("total")).longValue(),
                "不传 ccUsers 时被抄送人 /cc/my 必须看不到");
        assertEquals(0, flowCcMapper.selectByInstance(Long.valueOf(instanceId)).size(),
                "不传 ccUsers 时一条 flow_cc 都不应写");

        // 空数组与全空串等价于「没填」
        String title2 = "空抄送数组-" + System.nanoTime();
        Map<String, Object> empty = leaveRequest(title2, "请假事由：空抄送数组");
        empty.put("ccUsers", new ArrayList<String>());
        Map<String, Object> emptyResp = submit(WANG_FANG, empty, null);
        assertEquals(0, code(emptyResp), "空数组发起应成功：" + emptyResp);
        assertEquals(0, flowCcMapper.selectByInstance(
                Long.valueOf(String.valueOf(data(emptyResp).get("instanceId")))).size(),
                "空数组不得写抄送记录");
    }

    /** 幂等：同 Idempotency-Key + 同表单数据重复提交 → 同一实例，且抄送记录不重复。 */
    @Test
    @Order(4)
    void idempotentSubmitDoesNotDuplicateCcRecords() throws Exception {
        String title = "幂等追加抄送-" + System.nanoTime();
        Map<String, Object> req = leaveRequest(title, "请假事由：幂等重复提交");
        req.put("ccUsers", single("1005"));

        Map<String, Object> first = submit(WANG_FANG, req, "idem-cc-" + title);
        assertEquals(0, code(first), "首次发起应成功：" + first);
        String instanceId = String.valueOf(data(first).get("instanceId"));

        Map<String, Object> second = submit(WANG_FANG, req, "idem-cc-" + title);
        assertEquals(0, code(second), "重复提交应命中幂等返回成功：" + second);
        assertEquals(instanceId, String.valueOf(data(second).get("instanceId")),
                "幂等重复提交必须返回同一实例：" + second);

        assertEquals(1, ccUsers(detail(WANG_FANG, instanceId)).size(), "详情 ccUsers 只有 1 条");
        List<FlowCc> records = flowCcMapper.selectByInstance(Long.valueOf(instanceId));
        assertEquals(1, records.size(), "重复提交不得产生重复 flow_cc 记录：" + records.size());
        assertEquals(INITIATOR_CC_NODE_CODE, records.get(0).getNodeCode());
        assertEquals(INITIATOR_CC_NODE_NAME, records.get(0).getNodeName());
        assertEquals(0, records.get(0).getReadFlag().intValue());
        assertEquals(1L, ((Number) myCc(ZHAO_MIN, title).get("total")).longValue(),
                "被抄送人 /cc/my 只应看到 1 条");
    }

    /** 抄送人可以是发起人本人（抄送不是审批，不存在自审问题）。 */
    @Test
    @Order(5)
    void initiatorCanCcHimself() throws Exception {
        String title = "抄送给自己-" + System.nanoTime();
        Map<String, Object> req = leaveRequest(title, "请假事由：抄送给自己");
        req.put("ccUsers", single("1004"));
        Map<String, Object> resp = submit(WANG_FANG, req, null);
        assertEquals(0, code(resp), "抄送给自己应合法：" + resp);
        String instanceId = String.valueOf(data(resp).get("instanceId"));
        Map<String, Object> detail = detail(WANG_FANG, instanceId);
        List<Map<String, Object>> ccUsers = ccUsers(detail);
        assertEquals(1, ccUsers.size(), "发起人自己也应收到抄送：" + ccUsers);
        assertEquals("1004", String.valueOf(ccUsers.get(0).get("userId")));
        assertEquals("王芳", ccUsers.get(0).get("userName"));
    }

    // ==================== 测试辅助 ====================

    private Map<String, Object> leaveRequest(String title, String reason) {
        Map<String, Object> formData = new LinkedHashMap<String, Object>();
        formData.put("leaveType", "annual");
        formData.put("startDate", "2026-12-15");
        formData.put("endDate", "2026-12-16");
        formData.put("days", Integer.valueOf(2));
        formData.put("reason", reason);
        Map<String, Object> req = new LinkedHashMap<String, Object>();
        req.put("flowCode", "leave_flow");
        req.put("title", title);
        req.put("formData", formData);
        return req;
    }

    private List<String> single(String id) {
        List<String> ids = new ArrayList<String>();
        ids.add(id);
        return ids;
    }

    private Map<String, Object> submit(long userId, Map<String, Object> req, String idempotencyKey)
            throws Exception {
        org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder builder =
                post("/api/v1/instances")
                        .header("Authorization", token(userId))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(JsonUtils.toJson(req));
        if (idempotencyKey != null) {
            builder.header("Idempotency-Key", idempotencyKey);
        }
        return body(mockMvc.perform(builder).andReturn());
    }

    private Map<String, Object> detail(long userId, String instanceId) throws Exception {
        Map<String, Object> resp = body(mockMvc.perform(get("/api/v1/instances/" + instanceId)
                .header("Authorization", token(userId))).andReturn());
        assertEquals(0, code(resp), "详情应成功：" + resp);
        return data(resp);
    }

    private Map<String, Object> myCc(long userId, String keyword) throws Exception {
        Map<String, Object> resp = body(mockMvc.perform(get("/api/v1/cc/my")
                .param("keyword", keyword)
                .header("Authorization", token(userId))).andReturn());
        assertEquals(0, code(resp), "我的抄送应成功：" + resp);
        return data(resp);
    }

    private Map<String, Object> todo(long userId, String keyword) throws Exception {
        Map<String, Object> resp = body(mockMvc.perform(get("/api/v1/tasks/todo")
                .param("keyword", keyword)
                .header("Authorization", token(userId))).andReturn());
        assertEquals(0, code(resp), "待办查询应成功：" + resp);
        return data(resp);
    }

    private Map<String, Object> mine(long userId, String keyword) throws Exception {
        Map<String, Object> resp = body(mockMvc.perform(get("/api/v1/instances/mine")
                .param("keyword", keyword)
                .header("Authorization", token(userId))).andReturn());
        assertEquals(0, code(resp), "我的申请应成功：" + resp);
        return data(resp);
    }

    private String token(long userId) {
        return "Bearer " + tokenService.issue(Long.valueOf(userId), usernameOf(userId));
    }

    private String usernameOf(long userId) {
        if (userId == ADMIN) {
            return "admin";
        }
        if (userId == ZHANG_LEI) {
            return "zhang.lei";
        }
        if (userId == LI_NA) {
            return "li.na";
        }
        if (userId == ZHAO_MIN) {
            return "zhao.min";
        }
        return "wang.fang";
    }

    private Map<String, Object> body(MvcResult result) throws Exception {
        return JsonUtils.parseMap(result.getResponse().getContentAsString());
    }

    private int code(Map<String, Object> resp) {
        return ((Number) resp.get("code")).intValue();
    }

    private String msg(Map<String, Object> resp) {
        Object msg = resp.get("msg");
        return msg == null ? "" : String.valueOf(msg);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> data(Map<String, Object> resp) {
        return (Map<String, Object>) resp.get("data");
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> list(Map<String, Object> page) {
        return (List<Map<String, Object>>) page.get("list");
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> ccUsers(Map<String, Object> detail) {
        return (List<Map<String, Object>>) detail.get("ccUsers");
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> currentTasks(Map<String, Object> detail) {
        return (List<Map<String, Object>>) detail.get("currentTasks");
    }
}
