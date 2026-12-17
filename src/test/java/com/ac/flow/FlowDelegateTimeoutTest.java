package com.ac.flow;

import com.ac.common.security.TokenService;
import com.ac.common.util.JsonUtils;
import com.ac.flow.instance.entity.FlowInstance;
import com.ac.flow.instance.mapper.FlowInstanceMapper;
import com.ac.flow.task.entity.FlowRecord;
import com.ac.flow.task.entity.FlowTask;
import com.ac.flow.task.mapper.FlowRecordMapper;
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

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * 委托（需求 4.6.4）与超时提醒/自动动作（需求 4.6.5）契约测试。
 *
 * <p>覆盖：委托创建与列表契约、委托给自己 / 被委托人不存在 / 结束不晚于开始 → 40001、
 * 删除他人委托 → 40300；委托后引擎新建任务直接派给受托人（source_type=DELEGATE、记录原处理人）；
 * 委托未生效（已到期 / 流程范围不匹配）不改变任务归属；超时扫描写 REMIND 且同一任务只提醒一次；
 * AUTO_APPROVE 走与人工同意一致的引擎推进；TRANSFER_LEADER 转办给发起人直属上级；
 * 手工扫描接口权限（无 system:user:list → 40300）。</p>
 *
 * <p>定时任务在本测试类里关闭（app.task.timeout.sched.enabled=false），全部通过手工扫描接口触发。</p>
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:ac_delegate_timeout_test;MODE=MySQL;DATABASE_TO_UPPER=FALSE;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "app.task.timeout.sched.enabled=false"
})
@AutoConfigureMockMvc
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class FlowDelegateTimeoutTest {

    private static final long ADMIN = 1001L;
    private static final long ZHANG_LEI = 1002L;
    private static final long LI_NA = 1003L;
    private static final long WANG_FANG = 1004L;

    private static final DateTimeFormatter FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final AtomicLong CONFIG_ID = new AtomicLong(900000000000000000L);

    /** 用例 1 建的委托 id，用例 5 用来验证「只能删自己的」。 */
    private static String createdDelegateId;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private TokenService tokenService;

    @Autowired
    private FlowTaskMapper flowTaskMapper;

    @Autowired
    private FlowRecordMapper flowRecordMapper;

    @Autowired
    private FlowInstanceMapper flowInstanceMapper;

    @Autowired
    private DataSource dataSource;

    /** 委托创建 + 委托人列表 + 受托人生效列表。 */
    @Test
    @Order(1)
    void createDelegateAndList() throws Exception {
        String id = createDelegate(ZHANG_LEI, LI_NA, null,
                LocalDateTime.now().minusHours(1), LocalDateTime.now().plusDays(7));
        createdDelegateId = id;
        assertNotNull(id, "新建委托必须返回字符串 id");
        Map<String, Object> one = rows(getJson("/api/v1/delegates", ZHANG_LEI)).get(0);
        assertEquals("1002", String.valueOf(one.get("delegatorId")));
        assertEquals("张雷", one.get("delegatorName"));
        assertEquals("1003", String.valueOf(one.get("delegateId")));
        assertEquals("李娜", one.get("delegateName"));
        assertEquals(1, ((Number) one.get("status")).intValue());
        assertEquals(id, String.valueOf(one.get("id")), "列表 id 必须是字符串");
        assertTrue(one.containsKey("flowScope") && one.containsKey("startTime") && one.containsKey("endTime")
                && one.containsKey("remark"), "字段必须与契约一致：" + one);

        List<Map<String, Object>> mine = rows(getJson("/api/v1/delegates/mine", LI_NA));
        assertEquals(1, mine.size(), "受托人生效列表应有 1 条");
        assertEquals("1002", String.valueOf(mine.get(0).get("delegatorId")));
    }

    /** 不能委托给自己：40001。 */
    @Test
    @Order(2)
    void delegateToSelfIsRejected() throws Exception {
        Map<String, Object> resp = postDelegate(ZHANG_LEI, ZHANG_LEI, null,
                LocalDateTime.now().minusHours(1), LocalDateTime.now().plusDays(7));
        assertEquals(40001, code(resp), "委托给自己必须 40001：" + resp);
    }

    /** 被委托人必须存在且启用：40001。 */
    @Test
    @Order(3)
    void delegateToUnknownUserIsRejected() throws Exception {
        Map<String, Object> resp = postDelegate(ZHANG_LEI, 9999L, null,
                LocalDateTime.now().minusHours(1), LocalDateTime.now().plusDays(7));
        assertEquals(40001, code(resp), "被委托人不存在必须 40001：" + resp);
    }

    /** 结束时间必须晚于开始时间：40001。 */
    @Test
    @Order(4)
    void delegateEndMustBeAfterStart() throws Exception {
        Map<String, Object> resp = postDelegate(ZHANG_LEI, LI_NA, null,
                LocalDateTime.now().plusDays(2), LocalDateTime.now().plusDays(1));
        assertEquals(40001, code(resp), "结束不晚于开始必须 40001：" + resp);
    }

    /** 删除他人委托 → 40300；本人删除 → 成功。 */
    @Test
    @Order(5)
    void deleteOnlyOwnDelegate() throws Exception {
        Map<String, Object> forbidden = deleteJson("/api/v1/delegates/" + createdDelegateId, LI_NA);
        assertEquals(40300, code(forbidden), "删除他人委托必须 40300：" + forbidden);
        Map<String, Object> ok = deleteJson("/api/v1/delegates/" + createdDelegateId, ZHANG_LEI);
        assertEquals(0, code(ok), "本人删除应成功：" + ok);
        assertEquals(0, rows(getJson("/api/v1/delegates", ZHANG_LEI)).size(), "删除后列表应为空");
    }

    /** 委托已到期：新任务不再委托，仍派给原处理人。 */
    @Test
    @Order(6)
    void expiredDelegateDoesNotApplyToNewTask() throws Exception {
        String id = createDelegate(ZHANG_LEI, LI_NA, null,
                LocalDateTime.now().minusDays(3), LocalDateTime.now().minusDays(2));
        String title = "到期不委托-" + System.nanoTime();
        String instanceId = submitLeave(WANG_FANG, title, 2);
        Map<String, Object> task = onlyTodo(ZHANG_LEI, title);
        assertEquals("NORMAL", detailTaskSource(WANG_FANG, instanceId),
                "委托已到期，任务来源必须是 NORMAL");
        assertEquals(0L, todoTotal(LI_NA, title), "到期后受托人不应拿到任务");
        approve(ZHANG_LEI, String.valueOf(task.get("taskId")));
        deleteDelegate(ZHANG_LEI, id);
    }

    /** 流程范围不匹配：不委托（flow_scope=purchase_flow，单据是 leave_flow）。 */
    @Test
    @Order(7)
    void scopeMismatchDoesNotApply() throws Exception {
        String id = createDelegate(ZHANG_LEI, LI_NA, "purchase_flow",
                LocalDateTime.now().minusHours(1), LocalDateTime.now().plusDays(7));
        String title = "范围不匹配-" + System.nanoTime();
        String instanceId = submitLeave(WANG_FANG, title, 2);
        Map<String, Object> task = onlyTodo(ZHANG_LEI, title);
        assertEquals("NORMAL", detailTaskSource(WANG_FANG, instanceId), "流程范围不匹配时必须按原处理人派单");
        assertEquals(0L, todoTotal(LI_NA, title));
        approve(ZHANG_LEI, String.valueOf(task.get("taskId")));
        deleteDelegate(ZHANG_LEI, id);
    }

    /** 委托生效：引擎新建任务直接派给受托人，source_type=DELEGATE，原处理人可追溯。 */
    @Test
    @Order(8)
    void delegatedTaskGoesToDelegate() throws Exception {
        String id = createDelegate(ZHANG_LEI, LI_NA, null,
                LocalDateTime.now().minusHours(1), LocalDateTime.now().plusDays(7));
        String title = "委托派单-" + System.nanoTime();
        String instanceId = submitLeave(WANG_FANG, title, 2);

        assertEquals(0L, todoTotal(ZHANG_LEI, title), "委托期间原处理人张雷不应有待办");
        assertEquals(1L, todoTotal(LI_NA, title), "受托人李娜必须收到任务");
        Map<String, Object> liTask = onlyTodo(LI_NA, title);
        assertEquals("DELEGATE", detailTaskSource(WANG_FANG, instanceId), "任务来源必须是 DELEGATE");

        FlowTask task = flowTaskMapper.selectById(Long.valueOf(String.valueOf(liTask.get("taskId"))));
        assertEquals(Long.valueOf(LI_NA), task.getAssigneeId());
        assertEquals(Long.valueOf(ZHANG_LEI), task.getOriginalAssigneeId(), "必须记录原处理人");
        assertEquals("张雷", task.getOriginalAssigneeName());
        assertEquals(3, task.getSourceType().intValue(), "source_type=DELEGATE(3)");

        Map<String, Object> approved = approve(LI_NA, String.valueOf(liTask.get("taskId")));
        assertEquals(0, code(approved), "受托人审批应成功：" + approved);
        assertEquals(2, ((Number) data(approved).get("instanceStatus")).intValue(), "2 天请假走默认边完成");
        deleteDelegate(ZHANG_LEI, id);
    }

    /** 超时提醒：写 REMIND 记录、只提醒一次、GET /tasks/timeout 能看到；NONE 不推进。 */
    @Test
    @Order(9)
    void timeoutScanRemindsOnce() throws Exception {
        setConfig("task.timeout.remind.enabled", "true");
        setConfig("task.timeout.action", "NONE");
        setConfig("task.timeout.auto.hours", "72");

        String title = "超时提醒-" + System.nanoTime();
        String instanceId = submitLeave(WANG_FANG, title, 2);
        String taskId = String.valueOf(onlyTodo(ZHANG_LEI, title).get("taskId"));
        makeOverdue(taskId, 100);

        Map<String, Object> first = postScan(ADMIN);
        assertEquals(0, code(first), "手工扫描应成功：" + first);
        assertEquals("NONE", data(first).get("action"));
        assertTrue(((Number) data(first).get("scanned")).intValue() >= 1, "必须扫描到超时任务");
        assertTrue(((Number) data(first).get("reminded")).intValue() >= 1, "必须写一条提醒");
        assertEquals(1, flowRecordMapper.countByTaskAndAction(Long.valueOf(taskId), "REMIND"),
                "同一任务只提醒一次");
        assertEquals("超时提醒", lastRecordOpinion(Long.valueOf(instanceId), "REMIND"));
        assertEquals(0, flowTaskMapper.selectById(Long.valueOf(taskId)).getTaskStatus().intValue(),
                "NONE 只提醒，不推进任务");

        Map<String, Object> second = postScan(ADMIN);
        assertEquals(0, ((Number) data(second).get("reminded")).intValue(), "重复扫描必须去重，不再写 REMIND");

        Map<String, Object> page = body(mockMvc.perform(get("/api/v1/tasks/timeout")
                .header("Authorization", token(ZHANG_LEI))).andReturn());
        assertEquals(0, code(page), "超时待办接口应成功：" + page);
        assertTrue(((Number) data(page).get("total")).longValue() >= 1L, "张雷名下应有超时待办");
        assertEquals(1, listData(data(page)).size());
        assertEquals(taskId, String.valueOf(listData(data(page)).get(0).get("taskId")));

        approve(ZHANG_LEI, taskId);
    }

    /** AUTO_APPROVE：超过阈值小时数后走与人工同意一致的引擎推进。 */
    @Test
    @Order(10)
    void timeoutAutoApproveAdvancesFlow() throws Exception {
        setConfig("task.timeout.remind.enabled", "true");
        setConfig("task.timeout.action", "AUTO_APPROVE");
        setConfig("task.timeout.auto.hours", "72");

        String title = "超时自动通过-" + System.nanoTime();
        String instanceId = submitLeave(ZHANG_LEI, title, 2);
        // zhang.lei 直属主管是自己，BR-08 上溯后任务落 admin（1001）
        String taskId = String.valueOf(onlyTodo(ADMIN, title).get("taskId"));
        makeOverdue(taskId, 100);

        Map<String, Object> scan = postScan(ADMIN);
        assertEquals(0, code(scan), "扫描应成功：" + scan);
        assertTrue(((Number) data(scan).get("autoApproved")).intValue() >= 1, "必须执行自动通过：" + scan);

        FlowTask task = flowTaskMapper.selectById(Long.valueOf(taskId));
        assertEquals(1, task.getTaskStatus().intValue(), "任务必须置 1 已同意");
        FlowInstance instance = flowInstanceMapper.selectById(Long.valueOf(instanceId));
        assertEquals(2, instance.getStatus().intValue(), "2 天请假自动通过后流程应完成");
        assertEquals("系统超时自动通过", lastRecordOpinion(Long.valueOf(instanceId), "APPROVE"));
    }

    /** TRANSFER_LEADER：转办给发起人直属上级（复用 transfer 逻辑）。 */
    @Test
    @Order(11)
    void timeoutTransferLeaderTransfers() throws Exception {
        setConfig("task.timeout.remind.enabled", "true");
        setConfig("task.timeout.action", "TRANSFER_LEADER");
        setConfig("task.timeout.auto.hours", "72");

        String title = "超时转办-" + System.nanoTime();
        String instanceId = submitLeave(WANG_FANG, title, 3);
        // wang.fang 的直属主管是张雷：第一节点张雷同意 → 3 天请假进入人事审批（李娜）
        approve(ZHANG_LEI, String.valueOf(onlyTodo(ZHANG_LEI, title).get("taskId")));
        String liTaskId = String.valueOf(onlyTodo(LI_NA, title).get("taskId"));
        makeOverdue(liTaskId, 100);

        Map<String, Object> scan = postScan(ADMIN);
        assertEquals(0, code(scan), "扫描应成功：" + scan);
        assertTrue(((Number) data(scan).get("transferred")).intValue() >= 1, "必须执行自动转办：" + scan);

        FlowTask original = flowTaskMapper.selectById(Long.valueOf(liTaskId));
        assertEquals(3, original.getTaskStatus().intValue(), "原任务必须置 3 已转办");
        assertEquals(0L, todoTotal(LI_NA, title), "李娜的待办必须消失");
        Map<String, Object> leaderTask = onlyTodo(ZHANG_LEI, title);
        FlowTask transferred = flowTaskMapper.selectById(Long.valueOf(String.valueOf(leaderTask.get("taskId"))));
        assertEquals(Long.valueOf(ZHANG_LEI), transferred.getAssigneeId(), "必须转办给发起人直属上级张雷");
        assertEquals(1, transferred.getSourceType().intValue(), "新任务 source_type=TRANSFER(1)");
        assertEquals("系统超时自动转办", lastRecordOpinion(Long.valueOf(instanceId), "TRANSFER"));
        assertEquals(1, flowInstanceMapper.selectById(Long.valueOf(instanceId)).getStatus().intValue(),
                "转办不改变实例状态");
        approve(ZHANG_LEI, String.valueOf(leaderTask.get("taskId")));
    }

    /** 手工扫描接口权限：没有 system:user:list → 40300。 */
    @Test
    @Order(12)
    void timeoutScanRequiresAdminPerm() throws Exception {
        Map<String, Object> resp = postScan(ZHANG_LEI);
        assertEquals(40300, code(resp), "无 system:user:list 权限必须 40300：" + resp);
    }

    // ==================== 测试辅助 ====================

    private String createDelegate(long operatorId, long delegateId, String flowScope,
                                  LocalDateTime start, LocalDateTime end) throws Exception {
        Map<String, Object> resp = postDelegate(operatorId, delegateId, flowScope, start, end);
        assertEquals(0, code(resp), "新建委托应成功：" + resp);
        Map<String, Object> data = data(resp);
        assertTrue(data.get("id") instanceof String, "委托 id 必须以字符串返回：" + data);
        return String.valueOf(data.get("id"));
    }

    private Map<String, Object> postDelegate(long operatorId, long delegateId, String flowScope,
                                             LocalDateTime start, LocalDateTime end) throws Exception {
        Map<String, Object> req = new LinkedHashMap<String, Object>();
        req.put("delegateId", String.valueOf(delegateId));
        req.put("flowScope", flowScope);
        req.put("startTime", start.format(FMT));
        req.put("endTime", end.format(FMT));
        req.put("remark", "契约用例");
        return postJson("/api/v1/delegates", operatorId, req);
    }

    private void deleteDelegate(long operatorId, String id) throws Exception {
        Map<String, Object> resp = deleteJson("/api/v1/delegates/" + id, operatorId);
        assertEquals(0, code(resp), "删除委托应成功：" + resp);
    }

    private Map<String, Object> deleteJson(String path, long userId) throws Exception {
        return body(mockMvc.perform(delete(path)
                .header("Authorization", token(userId))).andReturn());
    }

    private Map<String, Object> getJson(String path, long userId) throws Exception {
        return body(mockMvc.perform(get(path)
                .header("Authorization", token(userId))).andReturn());
    }

    private Map<String, Object> postJson(String path, long userId, Object req) throws Exception {
        return body(mockMvc.perform(post(path)
                .header("Authorization", token(userId))
                .contentType(MediaType.APPLICATION_JSON)
                .content(JsonUtils.toJson(req))).andReturn());
    }

    private String submitLeave(long initiatorId, String title, int days) throws Exception {
        Map<String, Object> formData = new LinkedHashMap<String, Object>();
        formData.put("leaveType", "annual");
        formData.put("startDate", "2026-12-15");
        formData.put("endDate", "2026-12-16");
        formData.put("days", Integer.valueOf(days));
        formData.put("reason", "委托/超时契约用例");
        Map<String, Object> req = new LinkedHashMap<String, Object>();
        req.put("flowCode", "leave_flow");
        req.put("title", title);
        req.put("formData", formData);
        Map<String, Object> resp = postJson("/api/v1/instances", initiatorId, req);
        assertEquals(0, code(resp), "发起应成功：" + resp);
        return String.valueOf(data(resp).get("instanceId"));
    }

    private Map<String, Object> approve(long userId, String taskId) throws Exception {
        Map<String, Object> req = new LinkedHashMap<String, Object>();
        req.put("opinion", "同意");
        return postJson("/api/v1/tasks/" + taskId + "/approve", userId, req);
    }

    private Map<String, Object> onlyTodo(long userId, String keyword) throws Exception {
        Map<String, Object> page = todo(userId, keyword);
        assertEquals(1L, ((Number) page.get("total")).longValue(), "该用户该单应恰好 1 条待办：" + page);
        return listData(page).get(0);
    }

    private long todoTotal(long userId, String keyword) throws Exception {
        return ((Number) todo(userId, keyword).get("total")).longValue();
    }

    private Map<String, Object> todo(long userId, String keyword) throws Exception {
        Map<String, Object> resp = body(mockMvc.perform(get("/api/v1/tasks/todo")
                .param("keyword", keyword)
                .header("Authorization", token(userId))).andReturn());
        assertEquals(0, code(resp), "待办查询应成功：" + resp);
        return data(resp);
    }

    private String detailTaskSource(long viewerId, String instanceId) throws Exception {
        Map<String, Object> detail = body(mockMvc.perform(get("/api/v1/instances/" + instanceId)
                .header("Authorization", token(viewerId))).andReturn());
        assertEquals(0, code(detail), "详情应成功：" + detail);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> tasks = (List<Map<String, Object>>) data(detail).get("currentTasks");
        assertEquals(1, tasks.size(), "当前应只有 1 条待办：" + tasks);
        return String.valueOf(tasks.get(0).get("sourceType"));
    }

    private Map<String, Object> postScan(long userId) throws Exception {
        return body(mockMvc.perform(post("/api/v1/tasks/timeout/scan")
                .header("Authorization", token(userId))).andReturn());
    }

    private void makeOverdue(String taskId, long hoursAgo) throws Exception {
        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement(
                     "UPDATE flow_task SET due_time = ? WHERE id = ?")) {
            statement.setTimestamp(1, Timestamp.valueOf(LocalDateTime.now().minusHours(hoursAgo)));
            statement.setLong(2, Long.parseLong(taskId));
            statement.executeUpdate();
        }
    }

    private void setConfig(String key, String value) throws Exception {
        try (Connection connection = dataSource.getConnection()) {
            try (PreparedStatement delete = connection.prepareStatement(
                    "DELETE FROM sys_config WHERE config_key = ?")) {
                delete.setString(1, key);
                delete.executeUpdate();
            }
            try (PreparedStatement insert = connection.prepareStatement(
                    "INSERT INTO sys_config (id, config_key, config_value, deleted, version_no) VALUES (?, ?, ?, 0, 0)")) {
                insert.setLong(1, CONFIG_ID.incrementAndGet());
                insert.setString(2, key);
                insert.setString(3, value);
                insert.executeUpdate();
            }
        }
    }

    private String lastRecordOpinion(Long instanceId, String action) {
        String opinion = null;
        for (FlowRecord record : flowRecordMapper.selectByInstance(instanceId)) {
            if (action.equals(record.getAction())) {
                opinion = record.getOpinion();
            }
        }
        return opinion;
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
    private List<Map<String, Object>> listData(Map<String, Object> source) {
        return (List<Map<String, Object>>) source.get("list");
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> rows(Map<String, Object> resp) {
        return (List<Map<String, Object>>) resp.get("data");
    }
}
