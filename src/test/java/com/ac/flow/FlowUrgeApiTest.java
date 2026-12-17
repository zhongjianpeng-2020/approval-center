package com.ac.flow;

import com.ac.common.security.TokenService;
import com.ac.common.util.JsonUtils;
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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * 催办（FR-APV-09 前半）契约测试：真实 Spring 上下文 + 真实 H2 内存库 + 真实鉴权拦截器（全部走 HTTP）。
 *
 * <p>覆盖：</p>
 * 1) 发起人催办成功：处理人收到 1 条 URGE 站内信（标题/内容/实例），详情 records 多一条 action=URGE
 *    （operator=发起人、opinion=催办、nodeCode/nodeName=当前节点），canUrge 不受限频窗口影响仍为 true，
 *    实例状态/待办不变；canUrge：发起人 true、普通处理人 false、管理员（perms 含 *）true；
 * 2) 非发起人且非管理员催办 → 40300，不写 URGE 记录、不发消息；管理员（perms 含 *）可催办；
 * 3) 限频：默认 4 小时内第二次催办 → 40001「催办过于频繁…剩余 N 分钟」，不新增记录/消息；
 *    配置 task.urge.interval.minutes=1 且把最近 URGE 记录回拨 3 分钟后可再次催办，且每次催办各写一条 URGE 记录；
 * 4) 实例 status!=1（已撤回）催办 → 40001 且 canUrge=false；实例不存在 → 40400；未登录 → 40100。
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:ac_urge_api_test;MODE=MySQL;DATABASE_TO_UPPER=FALSE;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "app.task.timeout.sched.enabled=false",
        "app.log.retention.enabled=false"
})
@AutoConfigureMockMvc
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class FlowUrgeApiTest {

    private static final long ADMIN = 1001L;
    private static final long ZHANG_LEI = 1002L;
    private static final long WANG_FANG = 1004L;
    private static final long ZHAO_MIN = 1005L;
    private static final String FIRST_NODE_CODE = "n_leader";
    private static final String FIRST_NODE_NAME = "直属主管审批";

    private static final AtomicLong CONFIG_ID = new AtomicLong(920000000000000000L);

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private TokenService tokenService;

    @Autowired
    private DataSource dataSource;

    /** 发起人催办成功：URGE 消息 + URGE 轨迹 + canUrge 语义。 */
    @Test
    @Order(1)
    void initiatorUrgeSendsUrgeMessageAndWritesUrgeRecord() throws Exception {
        String title = "催办端到端-" + System.nanoTime();
        Map<String, Object> submitted = submitLeave(WANG_FANG, title);
        String instanceId = String.valueOf(submitted.get("instanceId"));
        assertNotNull(instanceId);
        assertEquals(1, ((Number) submitted.get("status")).intValue(), "实例初始状态应为 1（审批中）");

        // canUrge：发起人 true；普通处理人（非发起人、非管理员）false；管理员（perms 含 *）true
        assertEquals(Boolean.TRUE, detail(WANG_FANG, instanceId).get("canUrge"), "发起人详情 canUrge 应为 true");
        assertEquals(Boolean.FALSE, detail(ZHANG_LEI, instanceId).get("canUrge"), "非发起人处理人详情 canUrge 应为 false");
        assertEquals(Boolean.TRUE, detail(ADMIN, instanceId).get("canUrge"), "管理员（perms 含 *）详情 canUrge 应为 true");

        assertEquals(0L, total(urgeMessages(ZHANG_LEI, title)), "催办前处理人不应有 URGE 消息");

        Map<String, Object> urged = postEmpty("/api/v1/instances/" + instanceId + "/urge", WANG_FANG);
        assertEquals(0, code(urged), "发起人催办应成功：" + urged);
        assertNull(urged.get("data"), "催办成功 data 应为 null");

        // 处理人（张雷）收到 1 条 URGE 消息
        Map<String, Object> urgePage = urgeMessages(ZHANG_LEI, title);
        assertEquals(1L, total(urgePage), "处理人应恰好收到 1 条 URGE 消息：" + urgePage);
        Map<String, Object> urgeMsg = list(urgePage).get(0);
        assertEquals("URGE", urgeMsg.get("msgType"));
        assertEquals("超时提醒：" + title, urgeMsg.get("title"));
        assertTrue(String.valueOf(urgeMsg.get("content")).contains(FIRST_NODE_NAME),
                "URGE content 应包含当前节点名：" + urgeMsg.get("content"));
        assertTrue(String.valueOf(urgeMsg.get("content")).contains("请及时处理"),
                "URGE content 应为催办提醒文案：" + urgeMsg.get("content"));
        assertEquals(instanceId, String.valueOf(urgeMsg.get("instanceId")), "URGE 消息应关联该实例");
        assertEquals(0, ((Number) urgeMsg.get("readFlag")).intValue(), "新 URGE 消息未读");

        // 详情 records 出现 URGE 轨迹
        Map<String, Object> afterDetail = detail(WANG_FANG, instanceId);
        Map<String, Object> urgeRecord = lastRecordOfAction(records(afterDetail), "URGE");
        assertNotNull(urgeRecord, "详情 records 必须出现 action=URGE 的轨迹：" + records(afterDetail));
        assertEquals("王芳", urgeRecord.get("operatorName"), "URGE 轨迹操作人应为发起人王芳");
        assertEquals("1004", String.valueOf(urgeRecord.get("operatorId")));
        assertEquals("催办", urgeRecord.get("opinion"));
        assertEquals(FIRST_NODE_CODE, urgeRecord.get("nodeCode"), "URGE 轨迹节点应取实例当前节点");
        assertEquals(FIRST_NODE_NAME, urgeRecord.get("nodeName"));
        assertNull(urgeRecord.get("targetNodeCode"), "URGE 轨迹 targetNodeCode 为空");
        assertNotNull(urgeRecord.get("createTime"));
        assertEquals(1L, countUrgeRecords(instanceId), "第一次催办应写 1 条 URGE 记录");

        // canUrge 不表达限频窗口：催办后仍为 true
        assertEquals(Boolean.TRUE, afterDetail.get("canUrge"), "催办后（窗口内）发起人 canUrge 仍为 true");
        // 催办不改变实例状态、不处理待办
        Map<String, Object> instance = map(afterDetail.get("instance"));
        assertEquals(1, ((Number) instance.get("status")).intValue(), "催办不改变实例状态");
        assertEquals(FIRST_NODE_CODE, instance.get("currentNodeCode"), "催办不改变当前节点");
        Map<String, Object> todo = body(mockMvc.perform(get("/api/v1/tasks/todo")
                .param("keyword", title).param("pageSize", "10")
                .header("Authorization", token(ZHANG_LEI))).andReturn());
        assertEquals(0, code(todo), "处理人待办查询应成功：" + todo);
        assertEquals(1L, total(data(todo)), "催办不处理任务，处理人待办仍应存在");
    }

    /** 非发起人且非管理员催办 → 40300；管理员（perms 含 *）可催办。 */
    @Test
    @Order(2)
    void nonInitiatorUrgeIsForbiddenAndAdminCanUrge() throws Exception {
        String title = "催办权限-" + System.nanoTime();
        Map<String, Object> submitted = submitLeave(WANG_FANG, title);
        String instanceId = String.valueOf(submitted.get("instanceId"));

        Map<String, Object> byHandler = postEmpty("/api/v1/instances/" + instanceId + "/urge", ZHANG_LEI);
        assertEquals(40300, code(byHandler), "当前处理人但不是发起人 / 管理员，催办应 40300：" + byHandler);
        Map<String, Object> byOutsider = postEmpty("/api/v1/instances/" + instanceId + "/urge", ZHAO_MIN);
        assertEquals(40300, code(byOutsider), "无关人员催办应 40300：" + byOutsider);

        assertEquals(0L, countUrgeRecords(instanceId), "越权催办不得写 URGE 记录");
        assertEquals(0L, total(urgeMessages(ZHANG_LEI, title)), "越权催办不得发 URGE 消息");

        // 管理员（perms 含 *）可以催办
        Map<String, Object> byAdmin = postEmpty("/api/v1/instances/" + instanceId + "/urge", ADMIN);
        assertEquals(0, code(byAdmin), "管理员（perms 含 *）催办应成功：" + byAdmin);
        assertEquals(1L, total(urgeMessages(ZHANG_LEI, title)), "管理员催办后处理人应收到 1 条 URGE 消息");
        Map<String, Object> urgeRecord = lastRecordOfAction(records(detail(WANG_FANG, instanceId)), "URGE");
        assertNotNull(urgeRecord);
        assertEquals("系统管理员", urgeRecord.get("operatorName"), "管理员催办的轨迹操作人应为管理员");
        assertEquals("1001", String.valueOf(urgeRecord.get("operatorId")));
    }

    /** 限频：默认 4 小时内第二次 40001；配置可调；每次催办各写一条 URGE 记录。 */
    @Test
    @Order(3)
    void secondUrgeWithinIntervalIsRejectedAndIntervalIsConfigurable() throws Exception {
        String title = "催办限频-" + System.nanoTime();
        Map<String, Object> submitted = submitLeave(WANG_FANG, title);
        String instanceId = String.valueOf(submitted.get("instanceId"));

        Map<String, Object> first = postEmpty("/api/v1/instances/" + instanceId + "/urge", WANG_FANG);
        assertEquals(0, code(first), "第一次催办应成功：" + first);

        Map<String, Object> second = postEmpty("/api/v1/instances/" + instanceId + "/urge", WANG_FANG);
        assertEquals(40001, code(second), "默认 4 小时内第二次催办应 40001：" + second);
        String msg = String.valueOf(second.get("msg"));
        assertTrue(msg.contains("催办过于频繁"), "msg 应包含 催办过于频繁：" + msg);
        assertTrue(msg.contains("分钟"), "msg 应给出剩余分钟数：" + msg);
        assertNull(second.get("data"), "限频失败 data 应为 null");
        assertEquals(1L, countUrgeRecords(instanceId), "被限频拦截的催办不得新增 URGE 记录");
        assertEquals(1L, total(urgeMessages(ZHANG_LEI, title)), "被限频拦截的催办不得重复发 URGE 消息");
        assertEquals(Boolean.TRUE, detail(WANG_FANG, instanceId).get("canUrge"),
                "限频窗口内 canUrge 仍返回 true，限频只由催办接口返回 40001");

        // 自定义间隔 1 分钟：把最近一条 URGE 记录时间回拨 3 分钟后允许再次催办
        setConfig("task.urge.interval.minutes", "1");
        try {
            backdateUrgeRecords(instanceId, 3);
            Map<String, Object> third = postEmpty("/api/v1/instances/" + instanceId + "/urge", WANG_FANG);
            assertEquals(0, code(third), "配置间隔 1 分钟且记录回拨 3 分钟后再次催办应成功：" + third);
            assertEquals(2L, countUrgeRecords(instanceId), "同一实例多次催办每次各写一条 URGE 记录");
            assertEquals(2, countRecordsOfAction(records(detail(WANG_FANG, instanceId)), "URGE"),
                    "详情应展示 2 条 URGE 轨迹");
        } finally {
            deleteConfig("task.urge.interval.minutes");
        }
    }

    /** 实例必须 status=1、实例必须存在、必须登录。 */
    @Test
    @Order(4)
    void urgeRequiresActiveInstanceExistingInstanceAndLogin() throws Exception {
        String title = "催办状态-" + System.nanoTime();
        Map<String, Object> submitted = submitLeave(WANG_FANG, title);
        String instanceId = String.valueOf(submitted.get("instanceId"));
        assertEquals(0, code(postEmpty("/api/v1/instances/" + instanceId + "/withdraw", WANG_FANG)),
                "发起人撤回应成功");

        assertEquals(Boolean.FALSE, detail(WANG_FANG, instanceId).get("canUrge"),
                "实例已撤回（status=4）canUrge 必须为 false");

        Map<String, Object> ended = postEmpty("/api/v1/instances/" + instanceId + "/urge", WANG_FANG);
        assertEquals(40001, code(ended), "实例非 status=1 时催办应 40001：" + ended);
        assertTrue(String.valueOf(ended.get("msg")).contains("状态"), "msg 应说明流程状态不允许：" + ended.get("msg"));
        assertEquals(0L, countUrgeRecords(instanceId), "状态非法时不得写 URGE 记录");
        assertEquals(0L, total(urgeMessages(ZHANG_LEI, title)), "状态非法时不得发 URGE 消息");

        Map<String, Object> missing = postEmpty("/api/v1/instances/999999999999/urge", WANG_FANG);
        assertEquals(40400, code(missing), "实例不存在应 40400：" + missing);

        MvcResult unauthorized = mockMvc.perform(post("/api/v1/instances/" + instanceId + "/urge")).andReturn();
        assertEquals(40100, code(body(unauthorized)), "未登录催办应 40100");
    }

    // ==================== 测试辅助 ====================

    private Map<String, Object> submitLeave(long initiatorId, String title) throws Exception {
        Map<String, Object> formData = new LinkedHashMap<String, Object>();
        formData.put("leaveType", "annual");
        formData.put("startDate", "2026-12-15");
        formData.put("endDate", "2026-12-16");
        formData.put("days", Integer.valueOf(2));
        formData.put("reason", "催办契约用例");
        Map<String, Object> req = new LinkedHashMap<String, Object>();
        req.put("flowCode", "leave_flow");
        req.put("title", title);
        req.put("formData", formData);
        MvcResult result = mockMvc.perform(post("/api/v1/instances")
                .header("Authorization", token(initiatorId))
                .contentType(MediaType.APPLICATION_JSON)
                .content(JsonUtils.toJson(req))).andReturn();
        Map<String, Object> resp = body(result);
        assertEquals(0, code(resp), "发起审批应成功：" + resp);
        return data(resp);
    }

    private Map<String, Object> detail(long userId, String instanceId) throws Exception {
        Map<String, Object> resp = body(mockMvc.perform(get("/api/v1/instances/" + instanceId)
                .header("Authorization", token(userId))).andReturn());
        assertEquals(0, code(resp), "实例详情应成功：" + resp);
        return data(resp);
    }

    private Map<String, Object> urgeMessages(long userId, String title) throws Exception {
        MockHttpServletRequestBuilder builder = get("/api/v1/messages")
                .param("msgType", "URGE").param("keyword", title).param("pageSize", "100")
                .header("Authorization", token(userId));
        Map<String, Object> resp = body(mockMvc.perform(builder).andReturn());
        assertEquals(0, code(resp), "消息列表应成功：" + resp);
        return data(resp);
    }

    private Map<String, Object> postEmpty(String path, long userId) throws Exception {
        MvcResult result = mockMvc.perform(post(path)
                .header("Authorization", token(userId))).andReturn();
        return body(result);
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
    private Map<String, Object> map(Object value) {
        return (Map<String, Object>) value;
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> list(Map<String, Object> page) {
        return (List<Map<String, Object>>) page.get("list");
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> records(Map<String, Object> detail) {
        return (List<Map<String, Object>>) detail.get("records");
    }

    private long total(Map<String, Object> page) {
        return ((Number) page.get("total")).longValue();
    }

    private Map<String, Object> lastRecordOfAction(List<Map<String, Object>> records, String action) {
        Map<String, Object> found = null;
        for (Map<String, Object> record : records) {
            if (action.equals(record.get("action"))) {
                found = record;
            }
        }
        return found;
    }

    private int countRecordsOfAction(List<Map<String, Object>> records, String action) {
        int count = 0;
        for (Map<String, Object> record : records) {
            if (action.equals(record.get("action"))) {
                count++;
            }
        }
        return count;
    }

    private String token(long userId) {
        String username;
        if (userId == ADMIN) {
            username = "admin";
        } else if (userId == ZHANG_LEI) {
            username = "zhang.lei";
        } else if (userId == ZHAO_MIN) {
            username = "zhao.min";
        } else {
            username = "wang.fang";
        }
        return "Bearer " + tokenService.issue(Long.valueOf(userId), username);
    }

    private long countUrgeRecords(String instanceId) throws Exception {
        return countSql("SELECT COUNT(*) FROM flow_record WHERE instance_id = ? AND action = 'URGE' AND deleted = 0",
                Long.valueOf(instanceId));
    }

    private long countSql(String sql, Object... args) throws Exception {
        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            for (int i = 0; i < args.length; i++) {
                statement.setObject(i + 1, args[i]);
            }
            try (ResultSet resultSet = statement.executeQuery()) {
                resultSet.next();
                return resultSet.getLong(1);
            }
        }
    }

    private void execute(String sql, Object... args) throws Exception {
        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            for (int i = 0; i < args.length; i++) {
                statement.setObject(i + 1, args[i]);
            }
            statement.executeUpdate();
        }
    }

    private void backdateUrgeRecords(String instanceId, int minutesAgo) throws Exception {
        execute("UPDATE flow_record SET created_time = ? WHERE instance_id = ? AND action = 'URGE'",
                Timestamp.valueOf(LocalDateTime.now().minusMinutes(minutesAgo)), Long.valueOf(instanceId));
    }

    private void setConfig(String key, String value) throws Exception {
        deleteConfig(key);
        execute("INSERT INTO sys_config (id, config_key, config_value, deleted, version_no) VALUES (?, ?, ?, 0, 0)",
                Long.valueOf(CONFIG_ID.incrementAndGet()), key, value);
    }

    private void deleteConfig(String key) throws Exception {
        execute("DELETE FROM sys_config WHERE config_key = ?", key);
    }
}
