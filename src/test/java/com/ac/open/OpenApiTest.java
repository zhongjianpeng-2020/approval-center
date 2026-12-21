package com.ac.open;

import com.ac.common.security.TokenService;
import com.ac.common.util.JsonUtils;
import com.ac.flow.instance.entity.FlowInstance;
import com.ac.flow.instance.mapper.FlowInstanceMapper;
import com.ac.flow.task.entity.FlowTask;
import com.ac.flow.task.mapper.FlowTaskMapper;
import com.ac.open.entity.OpenCallbackLog;
import com.ac.open.entity.OpenInstance;
import com.ac.open.mapper.OpenCallbackLogMapper;
import com.ac.open.mapper.OpenInstanceMapper;
import com.ac.system.entity.SysUser;
import com.ac.system.mapper.SysUserMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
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

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/**
 * 开放平台（/api/v1/open-apps + /open/v1）契约测试，共 11 例：
 * 1) 创建应用只回一次密钥、列表不含密钥、重置密钥生效；
 * 2) 签名正确的 ping 返回 appKey/serverTime；
 * 3) 签名错误 → 40100；
 * 4) 时间戳超过 5 分钟 → 40100；
 * 5) 5 分钟内 nonce 重放 → 40100；
 * 6) 停用应用 → 40300；
 * 7) 发起审批成功；
 * 8) 同一 idempotencyKey 重复提交返回首次结果；
 * 9) 查询实例详情（含当前处理人）；
 * 10) 实例结束写回调日志并推送成功，手工重放可用；
 * 11) 缺 idempotencyKey → 40001；
 * 12) 指定 initiatorId=1004 发起：发起人/发起部门/首节点审批人按该用户走；
 * 13) 指定 initiatorUsername=zhang.lei 发起；
 * 14) 两个字段同时传且指向同一用户通过、指向不同用户 40001；
 * 15) 不存在的 id/username、非数字 id → 40001 且占位被清理；
 * 16) 已停用用户作为发起人 → 40001；
 * 17) 同一 idempotencyKey 重复提交直接返回首次结果，不重新解析发起人。
 *
 * <p>测试内关闭超时扫描与回调重试扫描（app.*.sched.enabled=false），回调由本地 HttpServer 接收，
 * 消息推送后轮询数据库断言，避免依赖固定睡眠时长。</p>
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:ac_open_api_test;MODE=MySQL;DATABASE_TO_UPPER=FALSE;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "app.task.timeout.sched.enabled=false",
        "app.open.callback.sched.enabled=false",
        "app.open.initiator-user-id=1001"
})
@AutoConfigureMockMvc
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class OpenApiTest {

    private static final long ADMIN = 1001L;
    private static final String APP_KEY = "leave-app";
    private static final String FLOW_CODE = "leave_flow";

    private static HttpServer callbackServer;
    private static int callbackPort;
    private static final AtomicInteger CALLBACK_HITS = new AtomicInteger(0);

    private static String appId;
    private static String appSecret;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private TokenService tokenService;

    @Autowired
    private FlowTaskMapper flowTaskMapper;

    @Autowired
    private FlowInstanceMapper flowInstanceMapper;

    @Autowired
    private OpenCallbackLogMapper openCallbackLogMapper;

    @Autowired
    private OpenInstanceMapper openInstanceMapper;

    @Autowired
    private SysUserMapper sysUserMapper;

    @BeforeAll
    static void startCallbackServer() throws IOException {
        callbackServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        callbackServer.createContext("/cb", new HttpHandler() {
            @Override
            public void handle(HttpExchange exchange) throws IOException {
                readAll(exchange.getRequestBody());
                CALLBACK_HITS.incrementAndGet();
                byte[] response = "{\"code\":0,\"msg\":\"ok\"}".getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json;charset=UTF-8");
                exchange.sendResponseHeaders(200, response.length);
                try (OutputStream output = exchange.getResponseBody()) {
                    output.write(response);
                }
            }
        });
        callbackServer.start();
        callbackPort = callbackServer.getAddress().getPort();
    }

    @AfterAll
    static void stopCallbackServer() {
        if (callbackServer != null) {
            callbackServer.stop(0);
        }
    }

    @Test
    @Order(1)
    void managementSecretIsReturnedOnceOnly() throws Exception {
        Map<String, Object> req = new LinkedHashMap<String, Object>();
        req.put("appName", "请假开放应用");
        req.put("appKey", APP_KEY);
        req.put("callbackUrl", "http://127.0.0.1:" + callbackPort + "/cb");
        req.put("remark", "联调应用");
        Map<String, Object> resp = body(mockMvc.perform(post("/api/v1/open-apps")
                .header("Authorization", adminToken())
                .contentType(MediaType.APPLICATION_JSON)
                .content(JsonUtils.toJson(req))).andReturn());
        assertEquals(0, code(resp), "创建应用应成功：" + resp);
        Map<String, Object> created = data(resp);
        appId = String.valueOf(created.get("id"));
        appSecret = String.valueOf(created.get("appSecret"));
        assertEquals(APP_KEY, created.get("appKey"));
        assertEquals(64, appSecret.length(), "密钥应为 32 字节十六进制（64 字符）");

        Map<String, Object> listResp = body(mockMvc.perform(get("/api/v1/open-apps")
                .header("Authorization", adminToken())).andReturn());
        assertEquals(0, code(listResp), "列表应成功：" + listResp);
        List<Map<String, Object>> rows = listData(data(listResp));
        assertEquals(1, rows.size(), "应只有 1 个应用：" + rows);
        assertFalse(rows.get(0).containsKey("appSecret"), "列表绝不能返回 appSecret：" + rows.get(0));
        assertEquals(APP_KEY, rows.get(0).get("appKey"));

        Map<String, Object> resetResp = body(mockMvc.perform(put("/api/v1/open-apps/" + appId + "/secret")
                .header("Authorization", adminToken())).andReturn());
        assertEquals(0, code(resetResp), "重置密钥应成功：" + resetResp);
        String newSecret = String.valueOf(data(resetResp).get("appSecret"));
        assertNotEquals(appSecret, newSecret, "重置后密钥必须变化");
        appSecret = newSecret;
    }

    @Test
    @Order(2)
    void signedPingReturnsAppKeyAndServerTime() throws Exception {
        long ts = System.currentTimeMillis();
        String nonce = UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        Map<String, Object> resp = body(mockMvc.perform(signed(get("/open/v1/ping"), APP_KEY, appSecret, ts, nonce,
                new byte[0])).andReturn());
        assertEquals(0, code(resp), "签名正确的 ping 应成功：" + resp);
        Map<String, Object> data = data(resp);
        assertEquals(APP_KEY, data.get("appKey"));
        assertNotNull(data.get("serverTime"), "serverTime 必须返回");
    }

    @Test
    @Order(3)
    void wrongSignatureIsRejected401() throws Exception {
        long ts = System.currentTimeMillis();
        String nonce = "sig-error-nonce";
        byte[] body = new byte[0];
        String sign = sign(APP_KEY, appSecret, ts, nonce, body);
        // 翻转最后一个十六进制字符，保持格式合法但签名不同
        String tampered = sign.substring(0, sign.length() - 1) + (sign.endsWith("a") ? "b" : "a");
        Map<String, Object> resp = body(mockMvc.perform(get("/open/v1/ping")
                .header("X-App-Key", APP_KEY)
                .header("X-Timestamp", String.valueOf(ts))
                .header("X-Nonce", nonce)
                .header("X-Sign", tampered)).andReturn());
        assertEquals(40100, code(resp), "签名错误必须 40100：" + resp);
        assertTrue(String.valueOf(resp.get("msg")).contains("签名"), "msg 应写明原因：" + resp);
    }

    @Test
    @Order(4)
    void expiredTimestampIsRejected401() throws Exception {
        long ts = System.currentTimeMillis() - 10L * 60L * 1000L;
        String nonce = "expired-ts-nonce";
        Map<String, Object> resp = body(mockMvc.perform(signed(get("/open/v1/ping"), APP_KEY, appSecret, ts, nonce,
                new byte[0])).andReturn());
        assertEquals(40100, code(resp), "时间戳过期必须 40100：" + resp);
        assertTrue(String.valueOf(resp.get("msg")).contains("时间戳"), "msg 应写明原因：" + resp);
    }

    @Test
    @Order(5)
    void nonceReplayIsRejected401() throws Exception {
        long ts = System.currentTimeMillis();
        String nonce = "replay-nonce-" + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        byte[] body = new byte[0];
        MvcResult first = mockMvc.perform(get("/open/v1/ping")
                .header("X-App-Key", APP_KEY)
                .header("X-Timestamp", String.valueOf(ts))
                .header("X-Nonce", nonce)
                .header("X-Sign", sign(APP_KEY, appSecret, ts, nonce, body))).andReturn();
        assertEquals(0, code(body(first)), "首次请求应成功：" + body(first));
        MvcResult second = mockMvc.perform(get("/open/v1/ping")
                .header("X-App-Key", APP_KEY)
                .header("X-Timestamp", String.valueOf(ts))
                .header("X-Nonce", nonce)
                .header("X-Sign", sign(APP_KEY, appSecret, ts, nonce, body))).andReturn();
        assertEquals(40100, code(body(second)), "nonce 重放必须 40100：" + body(second));
        assertTrue(String.valueOf(body(second).get("msg")).contains("nonce"), "msg 应写明原因：" + body(second));
    }

    @Test
    @Order(6)
    void disabledAppIsRejected403() throws Exception {
        Map<String, Object> req = new LinkedHashMap<String, Object>();
        req.put("appName", "待停用应用");
        req.put("appKey", "disabled-app");
        Map<String, Object> created = body(mockMvc.perform(post("/api/v1/open-apps")
                .header("Authorization", adminToken())
                .contentType(MediaType.APPLICATION_JSON)
                .content(JsonUtils.toJson(req))).andReturn());
        assertEquals(0, code(created), "创建应用应成功：" + created);
        String id = String.valueOf(data(created).get("id"));
        String secret = String.valueOf(data(created).get("appSecret"));
        Map<String, Object> disabled = body(mockMvc.perform(post("/api/v1/open-apps/" + id + "/disable")
                .header("Authorization", adminToken())).andReturn());
        assertEquals(0, code(disabled), "停用应成功：" + disabled);

        long ts = System.currentTimeMillis();
        String nonce = "disabled-nonce";
        Map<String, Object> resp = body(mockMvc.perform(signed(get("/open/v1/ping"), "disabled-app", secret, ts,
                nonce, new byte[0])).andReturn());
        assertEquals(40300, code(resp), "停用应用必须 40300：" + resp);
        assertTrue(String.valueOf(resp.get("msg")).contains("停用"), "msg 应写明原因：" + resp);
    }

    @Test
    @Order(7)
    void createInstanceSuccess() throws Exception {
        String bodyJson = JsonUtils.toJson(createReq(FLOW_CODE, "开放接口发起-成功", leaveFormData(2),
                "open-create-success"));
        Map<String, Object> resp = body(performSignedPost("/open/v1/instances", APP_KEY, appSecret,
                "create-nonce-" + UUID.randomUUID().toString().replace("-", "").substring(0, 8), bodyJson));
        assertEquals(0, code(resp), "发起审批应成功：" + resp);
        Map<String, Object> data = data(resp);
        assertNotNull(data.get("instanceId"));
        assertNotNull(data.get("instanceNo"));
        assertEquals(1, ((Number) data.get("status")).intValue(), "发起后应处于审批中");

        FlowInstance instance = flowInstanceMapper.selectById(Long.parseLong(String.valueOf(data.get("instanceId"))));
        assertNotNull(instance, "实例必须落库");
        assertEquals(ADMIN, instance.getInitiatorId().longValue(), "V1 默认发起人应为 admin(1001)");
        assertEquals("系统管理员", instance.getInitiatorName());
    }

    @Test
    @Order(8)
    void idempotentRepeatReturnsSameInstance() throws Exception {
        String idempotencyKey = "open-create-success";
        String bodyJson = JsonUtils.toJson(createReq(FLOW_CODE, "开放接口发起-成功", leaveFormData(2),
                idempotencyKey));
        Map<String, Object> first = body(performSignedPost("/open/v1/instances", APP_KEY, appSecret,
                "idem-nonce-1", bodyJson));
        assertEquals(0, code(first), "首次请求应成功：" + first);
        Map<String, Object> second = body(performSignedPost("/open/v1/instances", APP_KEY, appSecret,
                "idem-nonce-2", bodyJson));
        assertEquals(0, code(second), "重复请求应成功：" + second);
        assertEquals(String.valueOf(data(first).get("instanceNo")), String.valueOf(data(second).get("instanceNo")),
                "同一 idempotencyKey 必须返回首次实例号");
        assertEquals(String.valueOf(data(first).get("instanceId")), String.valueOf(data(second).get("instanceId")),
                "同一 idempotencyKey 必须返回首次实例 ID");
    }

    @Test
    @Order(9)
    void queryInstanceDetail() throws Exception {
        FlowInstance instance = latestOpenInstance();
        assertNotNull(instance, "应先有开放接口创建的实例");
        Map<String, Object> resp = body(mockMvc.perform(signed(get("/open/v1/instances/" + instance.getInstanceNo()),
                APP_KEY, appSecret, System.currentTimeMillis(),
                "query-nonce-" + UUID.randomUUID().toString().replace("-", "").substring(0, 8), new byte[0]))
                .andReturn());
        assertEquals(0, code(resp), "查询实例应成功：" + resp);
        Map<String, Object> data = data(resp);
        assertEquals(instance.getInstanceNo(), data.get("instanceNo"));
        assertEquals("请假审批", data.get("flowName"));
        assertEquals("系统管理员", data.get("initiatorName"));
        assertNotNull(data.get("currentNodeName"));
        List<Map<String, Object>> assignees = listOf(data.get("currentAssignees"));
        assertEquals(1, assignees.size(), "当前应有 1 个处理人：" + assignees);
        assertEquals(String.valueOf(ADMIN), String.valueOf(assignees.get(0).get("userId")));
    }

    @Test
    @Order(10)
    void callbackLogWrittenPushedAndReplayable() throws Exception {
        FlowInstance instance = latestOpenInstance();
        assertNotNull(instance);
        // 同意当前待办：leave_flow 天数=2 时 n_leader 通过后直接到 end，实例结束（status=2）
        List<FlowTask> tasks = flowTaskMapper.selectByInstance(instance.getId());
        FlowTask pending = null;
        for (FlowTask task : tasks) {
            if (task.getTaskStatus() != null && task.getTaskStatus().intValue() == 0) {
                pending = task;
                break;
            }
        }
        assertNotNull(pending, "发起后应有待办：" + tasks);
        Map<String, Object> approve = body(mockMvc.perform(post("/api/v1/tasks/" + pending.getId() + "/approve")
                .header("Authorization", adminToken())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"opinion\":\"同意\"}")).andReturn());
        assertEquals(0, code(approve), "同意应成功：" + approve);

        OpenCallbackLog log = awaitCallbackLog(instance.getInstanceNo(), 1, 8000L);
        assertNotNull(log, "实例结束必须写入回调日志且推送成功");
        assertEquals("INSTANCE_FINISHED", log.getEventType());
        assertTrue(log.getPayload().contains(instance.getInstanceNo()), "回调报文必须含实例号");
        assertEquals(200, log.getResponseCode().intValue(), "第三方返回 200 才算成功");
        assertTrue(CALLBACK_HITS.get() >= 1, "本地回调接收器应收到至少 1 次请求");

        Map<String, Object> listResp = body(mockMvc.perform(get("/api/v1/open-apps/callback-logs")
                .param("appKey", APP_KEY).param("status", "1")
                .header("Authorization", adminToken())).andReturn());
        assertEquals(0, code(listResp), "回调日志查询应成功：" + listResp);
        List<Map<String, Object>> rows = listData(data(listResp));
        assertTrue(rows.size() >= 1, "至少 1 条成功回调日志：" + rows);
        assertFalse(String.valueOf(rows.get(0).get("payload")).isEmpty());

        Map<String, Object> replay = body(mockMvc.perform(post("/api/v1/open-apps/callback-logs/"
                + log.getId() + "/replay").header("Authorization", adminToken())).andReturn());
        assertEquals(0, code(replay), "手工重放应成功：" + replay);
        OpenCallbackLog replayed = awaitCallbackLog(instance.getInstanceNo(), 1, 5000L);
        assertNotNull(replayed, "重放后应再次推送成功");
        assertEquals(200, replayed.getResponseCode().intValue());
    }

    @Test
    @Order(11)
    void missingIdempotencyKeyIsRejected40001() throws Exception {
        String bodyJson = JsonUtils.toJson(createReq(FLOW_CODE, "缺幂等键", leaveFormData(2), null));
        Map<String, Object> resp = body(performSignedPost("/open/v1/instances", APP_KEY, appSecret,
                "no-idem-nonce", bodyJson));
        assertEquals(40001, code(resp), "缺 idempotencyKey 必须 40001：" + resp);
        assertTrue(String.valueOf(resp.get("msg")).contains("idempotencyKey"), "msg 应写明原因：" + resp);
    }

    @Test
    @Order(12)
    void initiatorIdOverridesDefaultInitiator() throws Exception {
        String idempotencyKey = "open-initiator-id-1004";
        String bodyJson = JsonUtils.toJson(createReq(FLOW_CODE, "开放接口发起-指定发起人ID", leaveFormData(2),
                idempotencyKey, "1004", null));
        Map<String, Object> resp = body(performSignedPost("/open/v1/instances", APP_KEY, appSecret,
                "init-id-nonce-" + UUID.randomUUID().toString().replace("-", "").substring(0, 8), bodyJson));
        assertEquals(0, code(resp), "指定 initiatorId 发起应成功：" + resp);
        FlowInstance instance = flowInstanceMapper.selectById(
                Long.parseLong(String.valueOf(data(resp).get("instanceId"))));
        assertNotNull(instance, "实例必须落库");
        assertEquals(1004L, instance.getInitiatorId().longValue(), "发起人应为 wang.fang(1004)");
        assertEquals("王芳", instance.getInitiatorName());
        assertEquals(2L, instance.getDeptId().longValue(), "发起部门应随发起人（技术部）");
        assertEquals("技术部", instance.getDeptName());

        FlowTask pending = firstPending(flowTaskMapper.selectByInstance(instance.getId()));
        assertNotNull(pending, "发起后应有待办");
        assertEquals("n_leader", pending.getNodeCode(), "首节点应为直属主管审批");
        assertEquals(1002L, pending.getAssigneeId().longValue(),
                "DEPT_LEADER 应按发起人所属部门解析为技术部负责人张雷(1002)");
        assertEquals("张雷", pending.getAssigneeName());

        Map<String, Object> detail = body(mockMvc.perform(signed(get("/open/v1/instances/" + instance.getInstanceNo()),
                APP_KEY, appSecret, System.currentTimeMillis(),
                "init-id-detail-" + UUID.randomUUID().toString().replace("-", "").substring(0, 8), new byte[0]))
                .andReturn());
        assertEquals(0, code(detail), "查询实例应成功：" + detail);
        assertEquals("王芳", data(detail).get("initiatorName"), "详情接口的发起人应为王芳");
        List<Map<String, Object>> assignees = listOf(data(detail).get("currentAssignees"));
        assertEquals(1, assignees.size(), "当前应有 1 个处理人：" + assignees);
        assertEquals("1002", String.valueOf(assignees.get(0).get("userId")), "当前处理人应为张雷");
    }

    @Test
    @Order(13)
    void initiatorUsernameOverridesDefaultInitiator() throws Exception {
        String bodyJson = JsonUtils.toJson(createReq(FLOW_CODE, "开放接口发起-指定发起人账号", leaveFormData(2),
                "open-initiator-username-zhang.lei", null, "zhang.lei"));
        Map<String, Object> resp = body(performSignedPost("/open/v1/instances", APP_KEY, appSecret,
                "init-username-nonce-" + UUID.randomUUID().toString().replace("-", "").substring(0, 8), bodyJson));
        assertEquals(0, code(resp), "指定 initiatorUsername 发起应成功：" + resp);
        FlowInstance instance = flowInstanceMapper.selectById(
                Long.parseLong(String.valueOf(data(resp).get("instanceId"))));
        assertNotNull(instance);
        assertEquals(1002L, instance.getInitiatorId().longValue(), "发起人应为 zhang.lei(1002)");
        assertEquals("张雷", instance.getInitiatorName());
        assertEquals("技术部", instance.getDeptName());
    }

    @Test
    @Order(14)
    void bothInitiatorFieldsSameUserPasses() throws Exception {
        String bodyJson = JsonUtils.toJson(createReq(FLOW_CODE, "开放接口发起-两个字段同一人", leaveFormData(2),
                "open-initiator-both-same", "1004", "wang.fang"));
        Map<String, Object> resp = body(performSignedPost("/open/v1/instances", APP_KEY, appSecret,
                "init-both-same-nonce-" + UUID.randomUUID().toString().replace("-", "").substring(0, 8), bodyJson));
        assertEquals(0, code(resp), "两个字段指向同一用户应通过：" + resp);
        FlowInstance instance = flowInstanceMapper.selectById(
                Long.parseLong(String.valueOf(data(resp).get("instanceId"))));
        assertEquals(1004L, instance.getInitiatorId().longValue());
        assertEquals("王芳", instance.getInitiatorName());
    }

    @Test
    @Order(15)
    void conflictingInitiatorFieldsRejected40001() throws Exception {
        String idempotencyKey = "open-initiator-conflict";
        String bodyJson = JsonUtils.toJson(createReq(FLOW_CODE, "开放接口发起-发起人冲突", leaveFormData(2),
                idempotencyKey, "1004", "zhang.lei"));
        Map<String, Object> resp = body(performSignedPost("/open/v1/instances", APP_KEY, appSecret,
                "init-conflict-nonce-" + UUID.randomUUID().toString().replace("-", "").substring(0, 8), bodyJson));
        assertEquals(40001, code(resp), "initiatorId 与 initiatorUsername 冲突必须 40001：" + resp);
        assertTrue(String.valueOf(resp.get("msg")).contains("指向不同用户"), "msg 应写明冲突原因：" + resp);
        OpenInstance reservation = openInstanceMapper.selectByAppKeyAndKey(APP_KEY, idempotencyKey);
        assertNull(reservation, "失败后幂等占位必须被物理删除，允许用同一 key 重试");
    }

    @Test
    @Order(16)
    void unknownOrMalformedInitiatorRejected40001() throws Exception {
        String unknownIdKey = "open-initiator-unknown-id";
        Map<String, Object> unknownId = body(performSignedPost("/open/v1/instances", APP_KEY, appSecret,
                "init-unknown-id-nonce-" + UUID.randomUUID().toString().replace("-", "").substring(0, 8),
                JsonUtils.toJson(createReq(FLOW_CODE, "不存在的发起人ID", leaveFormData(2), unknownIdKey,
                        "999999", null))));
        assertEquals(40001, code(unknownId), "不存在的 initiatorId 必须 40001：" + unknownId);
        assertTrue(String.valueOf(unknownId.get("msg")).contains("发起人不存在或已停用：999999"),
                "msg 应指明不存在的用户ID：" + unknownId);
        assertNull(openInstanceMapper.selectByAppKeyAndKey(APP_KEY, unknownIdKey), "失败后占位必须被清理");

        String unknownUsernameKey = "open-initiator-unknown-username";
        Map<String, Object> unknownUsername = body(performSignedPost("/open/v1/instances", APP_KEY, appSecret,
                "init-unknown-user-nonce-" + UUID.randomUUID().toString().replace("-", "").substring(0, 8),
                JsonUtils.toJson(createReq(FLOW_CODE, "不存在的发起人账号", leaveFormData(2), unknownUsernameKey,
                        null, "nobody.here"))));
        assertEquals(40001, code(unknownUsername), "不存在的 initiatorUsername 必须 40001：" + unknownUsername);
        assertTrue(String.valueOf(unknownUsername.get("msg")).contains("发起人不存在或已停用：nobody.here"),
                "msg 应指明不存在的账号：" + unknownUsername);
        assertNull(openInstanceMapper.selectByAppKeyAndKey(APP_KEY, unknownUsernameKey), "失败后占位必须被清理");

        String malformedKey = "open-initiator-malformed";
        Map<String, Object> malformed = body(performSignedPost("/open/v1/instances", APP_KEY, appSecret,
                "init-malformed-nonce-" + UUID.randomUUID().toString().replace("-", "").substring(0, 8),
                JsonUtils.toJson(createReq(FLOW_CODE, "非数字发起人ID", leaveFormData(2), malformedKey,
                        "wang.fang", null))));
        assertEquals(40001, code(malformed), "非数字 initiatorId 必须 40001：" + malformed);
        assertTrue(String.valueOf(malformed.get("msg")).contains("initiatorId 必须为数字用户ID"),
                "msg 应写明格式要求：" + malformed);
        assertNull(openInstanceMapper.selectByAppKeyAndKey(APP_KEY, malformedKey),
                "格式校验应在占用幂等键之前，失败不留占位");
    }

    @Test
    @Order(17)
    void disabledInitiatorRejected40001() throws Exception {
        SysUser disabled = new SysUser();
        disabled.setId(19001L);
        disabled.setUsername("disabled.open");
        disabled.setPassword("not-a-real-password-hash");
        disabled.setSalt("00000000000000000000000000000000");
        disabled.setRealName("已停用账号");
        disabled.setDeptId(2L);
        disabled.setStatus(0);
        disabled.setDeleted(0);
        sysUserMapper.insert(disabled);

        Map<String, Object> byId = body(performSignedPost("/open/v1/instances", APP_KEY, appSecret,
                "init-disabled-id-nonce-" + UUID.randomUUID().toString().replace("-", "").substring(0, 8),
                JsonUtils.toJson(createReq(FLOW_CODE, "停用发起人ID", leaveFormData(2), "open-initiator-disabled-id",
                        "19001", null))));
        assertEquals(40001, code(byId), "已停用用户作为 initiatorId 必须 40001：" + byId);
        assertTrue(String.valueOf(byId.get("msg")).contains("发起人不存在或已停用：19001"),
                "msg 应写明发起人不可用：" + byId);

        Map<String, Object> byUsername = body(performSignedPost("/open/v1/instances", APP_KEY, appSecret,
                "init-disabled-user-nonce-" + UUID.randomUUID().toString().replace("-", "").substring(0, 8),
                JsonUtils.toJson(createReq(FLOW_CODE, "停用发起人账号", leaveFormData(2),
                        "open-initiator-disabled-username", null, "disabled.open"))));
        assertEquals(40001, code(byUsername), "已停用用户作为 initiatorUsername 必须 40001：" + byUsername);
        assertTrue(String.valueOf(byUsername.get("msg")).contains("发起人不存在或已停用：disabled.open"),
                "msg 应写明发起人不可用：" + byUsername);
    }

    @Test
    @Order(18)
    void idempotentRepeatIgnoresInitiatorFields() throws Exception {
        String idempotencyKey = "open-initiator-idempotent";
        Map<String, Object> first = body(performSignedPost("/open/v1/instances", APP_KEY, appSecret,
                "init-idem-first-nonce-" + UUID.randomUUID().toString().replace("-", "").substring(0, 8),
                JsonUtils.toJson(createReq(FLOW_CODE, "开放接口发起-幂等不重解析发起人", leaveFormData(2),
                        idempotencyKey))));
        assertEquals(0, code(first), "首次（不传发起人）应成功：" + first);
        String instanceId = String.valueOf(data(first).get("instanceId"));
        FlowInstance instance = flowInstanceMapper.selectById(Long.parseLong(instanceId));
        assertEquals(ADMIN, instance.getInitiatorId().longValue(), "未传发起人时应回退默认 admin(1001)");

        // 同一 key 再次提交并传入与首次不同/冲突的发起人字段：直接返回首次结果，不重新解析发起人
        Map<String, Object> second = body(performSignedPost("/open/v1/instances", APP_KEY, appSecret,
                "init-idem-second-nonce-" + UUID.randomUUID().toString().replace("-", "").substring(0, 8),
                JsonUtils.toJson(createReq(FLOW_CODE, "开放接口发起-幂等不重解析发起人-改名", leaveFormData(2),
                        idempotencyKey, "1004", "zhang.lei"))));
        assertEquals(0, code(second), "幂等命中应直接返回首次结果：" + second);
        assertEquals(String.valueOf(data(first).get("instanceNo")), String.valueOf(data(second).get("instanceNo")),
                "应返回首次实例号");
        assertEquals(instanceId, String.valueOf(data(second).get("instanceId")), "应返回首次实例 ID");
        FlowInstance unchanged = flowInstanceMapper.selectById(Long.parseLong(instanceId));
        assertEquals(ADMIN, unchanged.getInitiatorId().longValue(), "幂等命中不重新解析发起人，实例发起人仍为 admin");
    }

    // ------------------------------------------------------------------ helpers

    private String adminToken() {
        return "Bearer " + tokenService.issue(Long.valueOf(ADMIN), "admin");
    }

    private Map<String, Object> createReq(String flowCode, String title, Map<String, Object> formData,
                                          String idempotencyKey) {
        Map<String, Object> req = new LinkedHashMap<String, Object>();
        req.put("flowCode", flowCode);
        req.put("title", title);
        req.put("formData", formData);
        req.put("idempotencyKey", idempotencyKey);
        return req;
    }

    private Map<String, Object> createReq(String flowCode, String title, Map<String, Object> formData,
                                          String idempotencyKey, String initiatorId, String initiatorUsername) {
        Map<String, Object> req = createReq(flowCode, title, formData, idempotencyKey);
        if (initiatorId != null) {
            req.put("initiatorId", initiatorId);
        }
        if (initiatorUsername != null) {
            req.put("initiatorUsername", initiatorUsername);
        }
        return req;
    }

    private FlowTask firstPending(List<FlowTask> tasks) {
        if (tasks == null) {
            return null;
        }
        for (FlowTask task : tasks) {
            if (task.getTaskStatus() != null && task.getTaskStatus().intValue() == 0) {
                return task;
            }
        }
        return null;
    }

    private Map<String, Object> leaveFormData(double days) {
        Map<String, Object> formData = new LinkedHashMap<String, Object>();
        formData.put("leaveType", "personal");
        formData.put("startDate", "2026-12-16");
        formData.put("endDate", "2026-12-17");
        formData.put("days", days);
        formData.put("reason", "开放接口联调");
        return formData;
    }

    private FlowInstance latestOpenInstance() {
        List<FlowInstance> instances = flowInstanceMapper.selectList(new LambdaQueryWrapper<FlowInstance>()
                .eq(FlowInstance::getFlowCode, FLOW_CODE)
                .eq(FlowInstance::getInitiatorId, Long.valueOf(ADMIN))
                .orderByDesc(FlowInstance::getId));
        return instances.isEmpty() ? null : instances.get(0);
    }

    private OpenCallbackLog awaitCallbackLog(String instanceNo, int expectedStatus, long timeoutMs)
            throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            List<OpenCallbackLog> logs = openCallbackLogMapper.selectList(
                    new LambdaQueryWrapper<OpenCallbackLog>()
                            .eq(OpenCallbackLog::getInstanceNo, instanceNo)
                            .orderByDesc(OpenCallbackLog::getId));
            if (!logs.isEmpty()) {
                OpenCallbackLog row = logs.get(0);
                if (row.getStatus() != null && row.getStatus().intValue() == expectedStatus) {
                    return row;
                }
            }
            Thread.sleep(200L);
        }
        List<OpenCallbackLog> logs = openCallbackLogMapper.selectList(
                new LambdaQueryWrapper<OpenCallbackLog>().eq(OpenCallbackLog::getInstanceNo, instanceNo));
        return logs.isEmpty() ? null : logs.get(0);
    }

    private MvcResult performSignedPost(String uri, String appKey, String secret, String nonce, String bodyJson)
            throws Exception {
        byte[] bodyBytes = bodyJson.getBytes(StandardCharsets.UTF_8);
        long timestamp = System.currentTimeMillis();
        return mockMvc.perform(signed(post(uri), appKey, secret, timestamp, nonce, bodyBytes)
                .contentType(MediaType.APPLICATION_JSON).content(bodyJson)).andReturn();
    }

    private MockHttpServletRequestBuilder signed(MockHttpServletRequestBuilder builder, String appKey,
                                                 String secret, long timestamp, String nonce, byte[] body)
            throws Exception {
        return builder.header("X-App-Key", appKey)
                .header("X-Timestamp", String.valueOf(timestamp))
                .header("X-Nonce", nonce)
                .header("X-Sign", sign(appKey, secret, timestamp, nonce, body));
    }

    private String sign(String appKey, String secret, long timestamp, String nonce, byte[] body) throws Exception {
        byte[] prefix = (appKey + String.valueOf(timestamp) + nonce).getBytes(StandardCharsets.UTF_8);
        byte[] canonical = new byte[prefix.length + body.length];
        System.arraycopy(prefix, 0, canonical, 0, prefix.length);
        System.arraycopy(body, 0, canonical, prefix.length, body.length);
        javax.crypto.Mac mac = javax.crypto.Mac.getInstance("HmacSHA256");
        mac.init(new javax.crypto.spec.SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        byte[] digest = mac.doFinal(canonical);
        StringBuilder builder = new StringBuilder(digest.length * 2);
        for (byte value : digest) {
            builder.append(String.format("%02x", value));
        }
        return builder.toString();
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
    private List<Map<String, Object>> listOf(Object value) {
        return (List<Map<String, Object>>) value;
    }

    private static void readAll(InputStream input) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] buffer = new byte[1024];
        int read;
        while ((read = input.read(buffer)) != -1) {
            output.write(buffer, 0, read);
        }
    }
}
