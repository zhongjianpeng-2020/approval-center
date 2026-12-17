package com.ac.flow;

import com.ac.common.security.TokenService;
import com.ac.common.util.JsonUtils;
import com.ac.flow.task.TaskSourceType;
import com.ac.flow.task.entity.FlowTask;
import com.ac.flow.task.mapper.FlowTaskMapper;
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

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * 审批任务高频动作契约测试：转办（transfer）与后加签（add-sign）。
 *
 * <p>覆盖（真实 Spring 上下文 + 真实 H2 + 真实鉴权拦截器，全部走 HTTP 契约）：</p>
 * 1) 转办成功：原处理人待办消失、新处理人待办出现、原任务 status=3、
 *    新任务 source_type=TRANSFER/source_task_id=原任务、轨迹写 TRANSFER，新处理人同意后流程照常走完；
 * 2) 转办给自己 → 40001；
 * 3) 非当前处理人转办 → 61003；
 * 4) 同一任务重复转办 → 61004；
 * 5) 后加签成功：加签任务 status=0/source_type=ADD_SIGN 与主任务同节点；
 *    主处理人同意后流程停在当前节点（不推进），加签人同意后流程才继续并完成；
 * 6) 前加签 signType=BEFORE：本人任务置 6（待办消失、不可办），前加签人同意后恢复 0，本人同意后才推进；
 * 7) 前加签任务被拒绝 → 与普通拒绝一致，实例终止 3，本人任务随实例失效（不再停留在 6）；
 * 8) 加签边界：加给自己 40001、非当前处理人 61003、等待态任务再操作 61004、未知加签类型 40001。
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:ac_task_action_test;MODE=MySQL;DATABASE_TO_UPPER=FALSE;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver"
})
@AutoConfigureMockMvc
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class FlowTaskActionTest {

    private static final long ADMIN = 1001L;
    private static final long ZHANG_LEI = 1002L;
    private static final long LI_NA = 1003L;
    private static final long WANG_FANG = 1004L;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private TokenService tokenService;

    @Autowired
    private FlowTaskMapper flowTaskMapper;

    /** 转办：原处理人（admin）待办消失、新处理人（wang.fang）待办出现，流程继续并完成。 */
    @Test
    @Order(1)
    void transferMovesTodoAndFlowContinues() throws Exception {
        String title = "转办验收-" + System.nanoTime();
        String instanceId = submitLeave(ZHANG_LEI, title, 2);
        String originalTaskId = String.valueOf(onlyTodo(ADMIN, title).get("taskId"));

        Map<String, Object> before = detail(ZHANG_LEI, instanceId);
        List<Map<String, Object>> beforeTasks = currentTasks(before);
        assertEquals(1, beforeTasks.size(), "发起后应只有 admin 一条待办任务");
        assertEquals("NORMAL", beforeTasks.get(0).get("sourceType"));

        Map<String, Object> resp = postAction(ADMIN, originalTaskId, "transfer",
                "{\"assigneeId\":\"1004\",\"opinion\":\"请代为处理\"}");
        assertEquals(0, code(resp), "转办应成功：" + resp);
        assertEquals(1, ((Number) data(resp).get("instanceStatus")).intValue(), "转办不改变实例状态");
        assertEquals("n_leader", data(resp).get("currentNodeCode"), "转办不改变实例当前节点");

        assertEquals(0L, ((Number) todo(ADMIN, title).get("total")).longValue(), "admin 待办必须消失");
        Map<String, Object> wangTodo = onlyTodo(WANG_FANG, title);
        String newTaskId = String.valueOf(wangTodo.get("taskId"));
        assertNotEquals(originalTaskId, newTaskId, "新处理人应该拿到一条新任务");

        Map<String, Object> after = detail(ZHANG_LEI, instanceId);
        List<Map<String, Object>> afterTasks = currentTasks(after);
        assertEquals(1, afterTasks.size(), "转办后详情只应剩新处理人的待办");
        assertEquals("1004", String.valueOf(afterTasks.get(0).get("assigneeId")));
        assertEquals("TRANSFER", afterTasks.get(0).get("sourceType"), "加签/转办来源必须能从详情看出来");

        List<Map<String, Object>> records = records(after);
        Map<String, Object> transferRecord = lastRecordOfAction(records, "TRANSFER");
        assertNotNull(transferRecord, "必须写入 action=TRANSFER 的轨迹");
        assertEquals("系统管理员", transferRecord.get("operatorName"));
        assertEquals("请代为处理", transferRecord.get("opinion"));
        assertEquals(null, transferRecord.get("targetNodeCode"), "转办 targetNodeCode 可为空");

        FlowTask original = flowTaskMapper.selectById(Long.valueOf(originalTaskId));
        assertEquals(3, original.getTaskStatus().intValue(), "原任务必须置 3（已转办）");
        FlowTask transferred = flowTaskMapper.selectById(Long.valueOf(newTaskId));
        assertEquals(Integer.valueOf(0), transferred.getTaskStatus(), "新任务必须 status=0");
        assertEquals(TaskSourceType.TRANSFER, transferred.getSourceType().intValue(), "新任务 source_type=TRANSFER");
        assertEquals(Long.valueOf(originalTaskId), transferred.getSourceTaskId(), "source_task_id 指向原任务");
        assertEquals("n_leader", transferred.getNodeCode(), "转办任务留在同一节点");

        Map<String, Object> approved = postAction(WANG_FANG, newTaskId, "approve", "{\"opinion\":\"同意\"}");
        assertEquals(0, code(approved), "新处理人同意应成功：" + approved);
        assertEquals(2, ((Number) data(approved).get("instanceStatus")).intValue(), "2 天请假走默认边直接完成");
        assertEquals("n_end", data(approved).get("currentNodeCode"));
        assertEquals(0L, ((Number) todo(WANG_FANG, title).get("total")).longValue());
    }

    /** 不能转办给自己：40001。 */
    @Test
    @Order(2)
    void transferToSelfIsRejected() throws Exception {
        String title = "转办给自己-" + System.nanoTime();
        String instanceId = submitLeave(ZHANG_LEI, title, 2);
        String taskId = String.valueOf(onlyTodo(ADMIN, title).get("taskId"));
        Map<String, Object> resp = postAction(ADMIN, taskId, "transfer",
                "{\"assigneeId\":\"1001\",\"opinion\":\"转给自己\"}");
        assertEquals(40001, code(resp), "转办给自己必须 40001：" + resp);
        assertEquals(1L, ((Number) todo(ADMIN, title).get("total")).longValue(), "失败时待办不能变");
        assertEquals(0, flowTaskMapper.selectById(Long.valueOf(taskId)).getTaskStatus().intValue());
        assertNotNull(instanceId);
    }

    /** 非当前处理人：61003。 */
    @Test
    @Order(3)
    void transferByNonAssigneeIsRejected() throws Exception {
        String title = "非本人转办-" + System.nanoTime();
        submitLeave(ZHANG_LEI, title, 2);
        String adminTaskId = String.valueOf(onlyTodo(ADMIN, title).get("taskId"));
        Map<String, Object> resp = postAction(ZHANG_LEI, adminTaskId, "transfer",
                "{\"assigneeId\":\"1004\",\"opinion\":\"替别人转办\"}");
        assertEquals(61003, code(resp), "非当前处理人必须 61003：" + resp);
    }

    /** 重复转办同一任务：61004（原任务已是 3 已转办）。 */
    @Test
    @Order(4)
    void transferTwiceIsRejected() throws Exception {
        String title = "重复转办-" + System.nanoTime();
        submitLeave(ZHANG_LEI, title, 2);
        String adminTaskId = String.valueOf(onlyTodo(ADMIN, title).get("taskId"));
        Map<String, Object> first = postAction(ADMIN, adminTaskId, "transfer",
                "{\"assigneeId\":\"1004\",\"opinion\":\"第一次转办\"}");
        assertEquals(0, code(first), "第一次转办应成功：" + first);
        Map<String, Object> second = postAction(ADMIN, adminTaskId, "transfer",
                "{\"assigneeId\":\"1003\",\"opinion\":\"第二次转办\"}");
        assertEquals(61004, code(second), "重复转办必须 61004：" + second);
    }

    /** 后加签：主任务同意后流程停在当前节点，加签人同意后才继续完成。 */
    @Test
    @Order(5)
    void addSignAfterKeepsFlowAtNodeUntilSignerHandled() throws Exception {
        String title = "后加签验收-" + System.nanoTime();
        String instanceId = submitLeave(ZHANG_LEI, title, 2);
        String adminTaskId = String.valueOf(onlyTodo(ADMIN, title).get("taskId"));

        Map<String, Object> resp = postAction(ADMIN, adminTaskId, "add-sign",
                "{\"assigneeIds\":[\"1003\"],\"signType\":\"AFTER\",\"opinion\":\"需要财务复核\"}");
        assertEquals(0, code(resp), "后加签应成功：" + resp);

        FlowTask signTask = findAddSignTask(instanceId);
        assertNotNull(signTask, "必须生成加签任务");
        assertEquals(0, signTask.getTaskStatus().intValue(), "加签任务 status=0");
        assertEquals(TaskSourceType.ADD_SIGN, signTask.getSourceType().intValue());
        assertEquals(LI_NA, signTask.getAssigneeId().longValue());
        assertEquals("n_leader", signTask.getNodeCode(), "加签任务与主任务同节点");
        assertEquals(Long.valueOf(adminTaskId), signTask.getSourceTaskId());

        Map<String, Object> afterSign = detail(ZHANG_LEI, instanceId);
        assertEquals(2, currentTasks(afterSign).size(), "详情应同时看到主任务与加签任务");
        Map<String, Object> signVo = currentTaskOfAssignee(afterSign, LI_NA);
        assertEquals("ADD_SIGN", signVo.get("sourceType"), "详情 currentTasks 必须暴露 sourceType");
        Map<String, Object> signRecord = lastRecordOfAction(records(afterSign), "ADD_SIGN");
        assertNotNull(signRecord, "必须写入 action=ADD_SIGN 的轨迹");
        assertEquals("需要财务复核", signRecord.get("opinion"));

        // 主处理人同意：节点不推进，实例当前节点不变，加签人待办出现
        Map<String, Object> adminApprove = postAction(ADMIN, adminTaskId, "approve",
                "{\"opinion\":\"同意，转加签\"}");
        assertEquals(0, code(adminApprove), "主任务同意应成功：" + adminApprove);
        assertEquals(1, ((Number) data(adminApprove).get("instanceStatus")).intValue(),
                "加签未处理完时实例必须仍在审批中（不完成）");
        assertEquals("n_leader", data(adminApprove).get("currentNodeCode"), "加签未处理完时不得推进节点");
        assertEquals(1L, ((Number) todo(LI_NA, title).get("total")).longValue(), "加签人待办必须出现");
        Map<String, Object> stuck = detail(ZHANG_LEI, instanceId);
        assertEquals(1, ((Number) instanceOf(stuck).get("status")).intValue(), "流程停在当前节点");
        assertEquals(1, currentTasks(stuck).size(), "此时只剩加签人一条待办");

        // 加签人同意后才继续：本用例 2 天请假 → n_cond 走默认边 → end 完成
        String signTaskId = String.valueOf(onlyTodo(LI_NA, title).get("taskId"));
        Map<String, Object> signerApprove = postAction(LI_NA, signTaskId, "approve", "{\"opinion\":\"复核通过\"}");
        assertEquals(0, code(signerApprove), "加签人同意应成功：" + signerApprove);
        assertEquals(2, ((Number) data(signerApprove).get("instanceStatus")).intValue(), "加签完成+主任务已同意后才完成");
        assertEquals(0L, ((Number) todo(LI_NA, title).get("total")).longValue());
    }

    /**
     * 前加签主链路：本人任务进入等待态 6（待办消失、不可办）→ 前加签人同意 → 本人任务恢复 0 →
     * 本人同意 → 才按既有节点推进逻辑走向下一节点。
     */
    @Test
    @Order(6)
    void beforeAddSignWaitsForSignerThenRestoresHandler() throws Exception {
        String title = "前加签验收-" + System.nanoTime();
        String instanceId = submitLeave(ZHANG_LEI, title, 2);
        String adminTaskId = String.valueOf(onlyTodo(ADMIN, title).get("taskId"));

        Map<String, Object> resp = postAction(ADMIN, adminTaskId, "add-sign",
                "{\"assigneeIds\":[\"1003\"],\"signType\":\"BEFORE\",\"opinion\":\"请李娜先复核\"}");
        assertEquals(0, code(resp), "前加签必须成功（不再返回 61009）：" + resp);
        assertEquals(1, ((Number) data(resp).get("instanceStatus")).intValue(), "前加签不改变实例状态");
        assertEquals("n_leader", data(resp).get("currentNodeCode"), "前加签不改变实例当前节点");

        // 本人任务进入等待态 6；前加签任务 status=0 / ADD_SIGN / BEFORE / 同节点 / 指向本人任务
        assertEquals(6, flowTaskMapper.selectById(Long.valueOf(adminTaskId)).getTaskStatus().intValue(),
                "前加签后本人任务必须进入等待态 6");
        FlowTask beforeTask = findAddSignTask(instanceId);
        assertNotNull(beforeTask, "必须生成前加签任务");
        assertEquals(0, beforeTask.getTaskStatus().intValue(), "前加签任务 status=0");
        assertEquals(TaskSourceType.ADD_SIGN, beforeTask.getSourceType().intValue());
        assertEquals("BEFORE", beforeTask.getSignType(), "必须标记 sign_type=BEFORE");
        assertEquals(LI_NA, beforeTask.getAssigneeId().longValue());
        assertEquals(Long.valueOf(adminTaskId), beforeTask.getSourceTaskId(), "source_task_id 指向本人任务");
        assertEquals("n_leader", beforeTask.getNodeCode(), "前加签任务与本人任务同节点");

        // 本人待办消失、不可办理；详情只剩前加签人一条待办
        assertEquals(0L, ((Number) todo(ADMIN, title).get("total")).longValue(), "前加签后本人待办必须消失");
        assertEquals(1L, ((Number) todo(LI_NA, title).get("total")).longValue(), "前加签人待办必须出现");
        Map<String, Object> waiting = detail(ADMIN, instanceId);
        assertEquals(1, currentTasks(waiting).size(), "等待期间详情只剩前加签人的待办");
        assertEquals("1003", String.valueOf(currentTasks(waiting).get(0).get("assigneeId")));
        assertEquals("BEFORE", currentTasks(waiting).get(0).get("signType"), "详情须暴露 signType=BEFORE");
        assertEquals(Boolean.FALSE, waiting.get("canApprove"), "本人处于等待态，不能审批");
        Map<String, Object> notAllowed = postAction(ADMIN, adminTaskId, "approve", "{\"opinion\":\"我要先批\"}");
        assertEquals(61004, code(notAllowed), "等待态的本人任务不可办理（61004）：" + notAllowed);

        // 前加签人同意 → 本人任务恢复 0，实例仍停在当前节点
        String beforeTaskId = String.valueOf(onlyTodo(LI_NA, title).get("taskId"));
        Map<String, Object> signerApprove = postAction(LI_NA, beforeTaskId, "approve", "{\"opinion\":\"复核通过\"}");
        assertEquals(0, code(signerApprove), "前加签人同意应成功：" + signerApprove);
        assertEquals(1, ((Number) data(signerApprove).get("instanceStatus")).intValue(),
                "前加签处理完 ≠ 节点完成，实例必须仍在审批中");
        assertEquals("n_leader", data(signerApprove).get("currentNodeCode"), "前加签处理完不得推进节点");
        assertEquals(0, flowTaskMapper.selectById(Long.valueOf(adminTaskId)).getTaskStatus().intValue(),
                "全部前加签处理完后本人任务必须恢复 0");
        assertEquals(1L, ((Number) todo(ADMIN, title).get("total")).longValue(), "本人待办必须恢复");
        assertEquals(0L, ((Number) todo(LI_NA, title).get("total")).longValue());
        assertEquals(Boolean.TRUE, detail(ADMIN, instanceId).get("canApprove"), "恢复后本人可再审批");

        // 本人同意 → 按既有节点推进逻辑继续（2 天请假走默认边，实例直接完成）
        Map<String, Object> adminApprove = postAction(ADMIN, adminTaskId, "approve", "{\"opinion\":\"同意\"}");
        assertEquals(0, code(adminApprove), "本人恢复后同意应成功：" + adminApprove);
        assertEquals(2, ((Number) data(adminApprove).get("instanceStatus")).intValue(), "本人同意后节点才推进并完成");
        assertEquals("n_end", data(adminApprove).get("currentNodeCode"));
        assertEquals(1, flowTaskMapper.selectById(Long.valueOf(beforeTaskId)).getTaskStatus().intValue(),
                "前加签任务保持已同意 1");
        assertEquals(1, flowTaskMapper.selectById(Long.valueOf(adminTaskId)).getTaskStatus().intValue());
    }

    /** 前加签任务被拒绝：与普通审批拒绝一致，实例终止 3，本人等待中的任务随实例失效。 */
    @Test
    @Order(7)
    void beforeAddSignRejectionTerminatesInstance() throws Exception {
        String title = "前加签拒绝-" + System.nanoTime();
        String instanceId = submitLeave(ZHANG_LEI, title, 2);
        String adminTaskId = String.valueOf(onlyTodo(ADMIN, title).get("taskId"));

        Map<String, Object> resp = postAction(ADMIN, adminTaskId, "add-sign",
                "{\"assigneeIds\":[\"1003\"],\"signType\":\"BEFORE\",\"opinion\":\"请李娜先复核\"}");
        assertEquals(0, code(resp), "前加签应成功：" + resp);
        assertEquals(0L, ((Number) todo(ADMIN, title).get("total")).longValue());

        String beforeTaskId = String.valueOf(onlyTodo(LI_NA, title).get("taskId"));
        Map<String, Object> rejected = postAction(LI_NA, beforeTaskId, "reject", "{\"opinion\":\"数据有问题\"}");
        assertEquals(0, code(rejected), "前加签人拒绝应成功：" + rejected);
        assertEquals(3, ((Number) data(rejected).get("instanceStatus")).intValue(), "拒绝后实例终止 3");

        Map<String, Object> after = detail(ZHANG_LEI, instanceId);
        assertEquals(3, ((Number) instanceOf(after).get("status")).intValue(), "实例状态必须为 3 已拒绝");
        assertEquals(0, currentTasks(after).size(), "实例终止后不得再有待办");
        assertEquals(2, flowTaskMapper.selectById(Long.valueOf(beforeTaskId)).getTaskStatus().intValue(),
                "前加签任务置 2 已拒绝");
        assertEquals(5, flowTaskMapper.selectById(Long.valueOf(adminTaskId)).getTaskStatus().intValue(),
                "本人等待中的任务随实例终止置 5 失效，不能永远停在 6");
        assertEquals(0L, ((Number) todo(ADMIN, title).get("total")).longValue(), "本人待办保持消失");
    }

    /** 前加签边界：加给自己 40001、非当前处理人 61003、等待态任务再操作 61004。 */
    @Test
    @Order(8)
    void beforeAddSignBoundaries() throws Exception {
        String title = "前加签边界-" + System.nanoTime();
        String instanceId = submitLeave(ZHANG_LEI, title, 2);
        String adminTaskId = String.valueOf(onlyTodo(ADMIN, title).get("taskId"));

        Map<String, Object> self = postAction(ADMIN, adminTaskId, "add-sign",
                "{\"assigneeIds\":[\"1001\"],\"signType\":\"BEFORE\",\"opinion\":\"加给自己\"}");
        assertEquals(40001, code(self), "不能前加签给自己：" + self);
        assertEquals(0, flowTaskMapper.selectById(Long.valueOf(adminTaskId)).getTaskStatus().intValue(),
                "校验失败不得改动本人任务状态");

        Map<String, Object> stranger = postAction(ZHANG_LEI, adminTaskId, "add-sign",
                "{\"assigneeIds\":[\"1003\"],\"signType\":\"BEFORE\",\"opinion\":\"替别人前加签\"}");
        assertEquals(61003, code(stranger), "非当前处理人必须 61003：" + stranger);

        Map<String, Object> ok = postAction(ADMIN, adminTaskId, "add-sign",
                "{\"assigneeIds\":[\"1003\"],\"signType\":\"BEFORE\",\"opinion\":\"请李娜先看\"}");
        assertEquals(0, code(ok), "前加签应成功：" + ok);
        assertEquals(1, flowTaskMapper.countPendingAtNode(Long.valueOf(instanceId), "n_leader"),
                "前加签后同节点只有加签人的待办（本人已置 6）");
        assertEquals(6, flowTaskMapper.selectById(Long.valueOf(adminTaskId)).getTaskStatus().intValue());

        Map<String, Object> again = postAction(ADMIN, adminTaskId, "add-sign",
                "{\"assigneeIds\":[\"1004\"],\"signType\":\"BEFORE\",\"opinion\":\"再加一次\"}");
        assertEquals(61004, code(again), "等待态任务再次加签必须 61004：" + again);
    }

    /** 未支持的加签形态：40001（61009 不再作为 BEFORE 的返回值）。 */
    @Test
    @Order(9)
    void unknownSignTypeIsRejected() throws Exception {
        String title = "未知加签类型-" + System.nanoTime();
        submitLeave(ZHANG_LEI, title, 2);
        String adminTaskId = String.valueOf(onlyTodo(ADMIN, title).get("taskId"));
        Map<String, Object> resp = postAction(ADMIN, adminTaskId, "add-sign",
                "{\"assigneeIds\":[\"1003\"],\"signType\":\"SIDE\",\"opinion\":\"旁签\"}");
        assertEquals(40001, code(resp), "未知加签类型必须 40001：" + resp);
        assertEquals(1, flowTaskMapper.selectByInstance(
                flowTaskMapper.selectById(Long.valueOf(adminTaskId)).getInstanceId()).size(),
                "未知加签类型不得生成任何任务");
    }

    /** 加签校验：不能加签给自己、同一节点同一人只能加签一次（均 40001）。 */
    @Test
    @Order(7)
    void addSignRejectsSelfAndDuplicateSigner() throws Exception {
        String title = "加签校验-" + System.nanoTime();
        String instanceId = submitLeave(ZHANG_LEI, title, 2);
        String adminTaskId = String.valueOf(onlyTodo(ADMIN, title).get("taskId"));

        Map<String, Object> self = postAction(ADMIN, adminTaskId, "add-sign",
                "{\"assigneeIds\":[\"1001\"],\"signType\":\"AFTER\",\"opinion\":\"加给自己\"}");
        assertEquals(40001, code(self), "不能加签给自己：" + self);
        assertEquals(1, flowTaskMapper.selectByInstance(Long.valueOf(instanceId)).size());

        Map<String, Object> ok = postAction(ADMIN, adminTaskId, "add-sign",
                "{\"assigneeIds\":[\"1003\"],\"signType\":\"AFTER\",\"opinion\":\"加签李娜\"}");
        assertEquals(0, code(ok), "首次加签应成功：" + ok);

        Map<String, Object> dup = postAction(ADMIN, adminTaskId, "add-sign",
                "{\"assigneeIds\":[\"1003\"],\"signType\":\"AFTER\",\"opinion\":\"再加一次\"}");
        assertEquals(40001, code(dup), "重复加签必须 40001：" + dup);
        assertEquals(2, flowTaskMapper.selectByInstance(Long.valueOf(instanceId)).size(),
                "重复加签被拒时不得生成第二条加签任务（1 主任务 + 1 加签任务）");
    }

    // ==================== 测试辅助 ====================

    private String submitLeave(long initiatorId, String title, int days) throws Exception {
        Map<String, Object> formData = new LinkedHashMap<String, Object>();
        formData.put("leaveType", "annual");
        formData.put("startDate", "2026-12-15");
        formData.put("endDate", "2026-12-16");
        formData.put("days", Integer.valueOf(days));
        formData.put("reason", "转办/加签契约用例");
        Map<String, Object> req = new LinkedHashMap<String, Object>();
        req.put("flowCode", "leave_flow");
        req.put("title", title);
        req.put("formData", formData);
        Map<String, Object> resp = body(mockMvc.perform(post("/api/v1/instances")
                .header("Authorization", token(initiatorId))
                .contentType(MediaType.APPLICATION_JSON)
                .content(JsonUtils.toJson(req))).andReturn());
        assertEquals(0, code(resp), "发起应成功：" + resp);
        String instanceId = String.valueOf(data(resp).get("instanceId"));
        assertNotNull(instanceId);
        return instanceId;
    }

    private Map<String, Object> postAction(long userId, String taskId, String action, String json) throws Exception {
        return body(mockMvc.perform(post("/api/v1/tasks/" + taskId + "/" + action)
                .header("Authorization", token(userId))
                .contentType(MediaType.APPLICATION_JSON)
                .content(json)).andReturn());
    }

    private Map<String, Object> todo(long userId, String keyword) throws Exception {
        Map<String, Object> resp = body(mockMvc.perform(get("/api/v1/tasks/todo")
                .param("keyword", keyword)
                .header("Authorization", token(userId))).andReturn());
        assertEquals(0, code(resp), "待办查询应成功：" + resp);
        return data(resp);
    }

    private Map<String, Object> onlyTodo(long userId, String keyword) throws Exception {
        Map<String, Object> page = todo(userId, keyword);
        assertEquals(1L, ((Number) page.get("total")).longValue(), "该用户该单应恰好 1 条待办：" + page);
        return list(page).get(0);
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
        } else {
            username = "wang.fang";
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
    private List<Map<String, Object>> list(Map<String, Object> page) {
        return (List<Map<String, Object>>) page.get("list");
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> currentTasks(Map<String, Object> detail) {
        return (List<Map<String, Object>>) detail.get("currentTasks");
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> records(Map<String, Object> detail) {
        return (List<Map<String, Object>>) detail.get("records");
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> instanceOf(Map<String, Object> detail) {
        return (Map<String, Object>) detail.get("instance");
    }

    private Map<String, Object> currentTaskOfAssignee(Map<String, Object> detail, long assigneeId) {
        for (Map<String, Object> task : currentTasks(detail)) {
            if (String.valueOf(assigneeId).equals(String.valueOf(task.get("assigneeId")))) {
                return task;
            }
        }
        return null;
    }

    private Map<String, Object> lastRecordOfAction(List<Map<String, Object>> records, String action) {
        Map<String, Object> found = null;
        for (Map<String, Object> record : records) {
            if (action.equals(record.get("action")) && found == null) {
                found = record;
            }
        }
        return found;
    }

    private FlowTask findAddSignTask(String instanceId) {
        for (FlowTask task : flowTaskMapper.selectByInstance(Long.valueOf(instanceId))) {
            if (task.getSourceType() != null && task.getSourceType().intValue() == TaskSourceType.ADD_SIGN) {
                return task;
            }
        }
        return null;
    }
}