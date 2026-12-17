package com.ac.flow;

import com.ac.common.security.TokenService;
import com.ac.common.util.JsonUtils;
import com.ac.flow.callback.FlowCallbackScanner;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * 回调节点（nodeType=callback）端到端契约测试：真实 Spring 上下文 + 真实 H2 内存库（data.sql 种子）
 * + 本地 com.sun.net.httpserver.HttpServer（随机端口，接收端逻辑内置在测试里）：
 * 1) 非法回调配置发布期 61008（缺 URL / 非 http）；合法 DSL 发布通过；
 * 2) start → approval(USER 1001) → callback(POST /ok) → end：admin 同意后流程直接结束，
 *    不生成 callback 的 flow_task / flow_record，请求体/URL 占位符替换正确、自定义请求头送达，
 *    flow_callback_log 写入 status=1、response_code=200；GET /api/v1/callbacks 契约正确；
 * 3) 回调失败（HTTP 500 / 不可达端口）时流程照常结束，记录 status=2、error 非空；
 * 4) 失败后由扫描器重试：把 next_retry_time 拨到过去触发 scanOnce，第 2 次请求成功 → status=1、retry_count=1；
 * 5) 手工重放：成功记录重放 status=1/200；失败记录重放 status=2/500；不存在记录 40400；
 * 6) /api/v1/callbacks/test 辅助接口直接发一次请求并返回结果。
 *
 * <p>定时扫描在测试里设为 1 小时后首触发，避免与用例抢跑；重试用例手工调用 scanOnce()。</p>
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:ac_flow_callback_test;MODE=MySQL;DATABASE_TO_UPPER=FALSE;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "app.flow.callback.initial-delay-ms=3600000",
        "app.flow.callback.scan-interval-ms=3600000"
})
@AutoConfigureMockMvc
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
public class FlowCallbackApiTest {

    private static final long ADMIN = 1001L;
    private static final String OK_PATH = "/ok";
    private static final String FAIL_PATH = "/fail";
    private static final String RETRY_PATH = "/retry";

    private static HttpServer server;
    private static ExecutorService serverExecutor;
    private static int port;
    private static final AtomicInteger RETRY_HITS = new AtomicInteger(0);
    private static final List<Map<String, Object>> RECEIVED =
            Collections.synchronizedList(new ArrayList<Map<String, Object>>());

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private TokenService tokenService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private FlowCallbackScanner scanner;

    @BeforeAll
    public static void startReceiver() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        serverExecutor = Executors.newFixedThreadPool(4);
        server.setExecutor(serverExecutor);
        server.createContext(OK_PATH, new HttpHandler() {
            @Override
            public void handle(HttpExchange exchange) throws IOException {
                String body = readBody(exchange);
                capture(exchange, body);
                respond(exchange, 200, "{\"ok\":true}");
            }
        });
        server.createContext(FAIL_PATH, new HttpHandler() {
            @Override
            public void handle(HttpExchange exchange) throws IOException {
                String body = readBody(exchange);
                capture(exchange, body);
                respond(exchange, 500, "server error");
            }
        });
        server.createContext(RETRY_PATH, new HttpHandler() {
            @Override
            public void handle(HttpExchange exchange) throws IOException {
                String body = readBody(exchange);
                capture(exchange, body);
                int hit = RETRY_HITS.incrementAndGet();
                respond(exchange, hit == 1 ? 500 : 200, hit == 1 ? "first attempt fails" : "{\"retry\":\"ok\"}");
            }
        });
        server.start();
        port = server.getAddress().getPort();
    }

    @AfterAll
    public static void stopReceiver() {
        if (server != null) {
            server.stop(0);
        }
        if (serverExecutor != null) {
            serverExecutor.shutdownNow();
        }
    }

    /* ==================== 1) 发布期校验 61008 ==================== */

    @Test
    @Order(1)
    public void publishRejectsIllegalCallbackNodes() throws Exception {
        String flowCode = "cb_bad_missing";
        Map<String, Object> created = createFlow(flowCode, callbackDsl(flowCode,
                "{\"nodeCode\":\"n_callback\",\"nodeType\":\"callback\",\"nodeName\":\"回调通知\"}"));
        assertEquals(0, code(created), "草稿创建应成功（回调配置在发布期校验）：" + created);
        Map<String, Object> published = publish(flowId(created));
        assertEquals(61008, code(published), "缺少 callbackUrl 发布必须 61008：" + published);
        assertTrue(String.valueOf(published.get("msg")).contains("callbackUrl"),
                "msg 应说明 callbackUrl，实际：" + published.get("msg"));
        assertEquals(0L, count("SELECT COUNT(*) FROM flow_model WHERE flow_code = ? AND status = 1", flowCode),
                "发布失败后流程不应变为已发布");

        String flowCode2 = "cb_bad_url";
        Map<String, Object> created2 = createFlow(flowCode2, callbackDsl(flowCode2,
                callbackNode("ftp://127.0.0.1/cb", "POST", null, null, null)));
        assertEquals(0, code(created2), "草稿创建应成功：" + created2);
        Map<String, Object> published2 = publish(flowId(created2));
        assertEquals(61008, code(published2), "非 http(s) callbackUrl 发布必须 61008：" + published2);
        assertTrue(String.valueOf(published2.get("msg")).contains("callbackUrl"),
                "msg 应说明 callbackUrl，实际：" + published2.get("msg"));
    }

    /* ==================== 2) 合法 DSL 发布通过 ==================== */

    @Test
    @Order(2)
    public void publishAcceptsValidCallbackDsl() throws Exception {
        Map<String, Object> created = createFlow("cb_ok_flow", okFlowDsl());
        assertEquals(0, code(created), "创建合法 callback 流程应成功：" + created);
        Map<String, Object> published = publish(flowId(created));
        assertEquals(0, code(published), "合法 callback DSL 发布必须通过：" + published);
        assertEquals(1L, count("SELECT COUNT(*) FROM flow_model WHERE flow_code = 'cb_ok_flow' AND status = 1"),
                "发布后状态应为 1");
    }

    /* ==================== 3) 成功回调：占位符 / 请求头 / 日志 / 列表接口 ==================== */

    @Test
    @Order(3)
    public void callbackNodeSendsRenderedRequestAndFlowEnds() throws Exception {
        String title = "回调端到端-" + System.nanoTime();
        Map<String, Object> submitted = submit("cb_ok_flow", title, formData());
        assertEquals(0, code(submitted), "发起应成功：" + submitted);
        String instanceId = String.valueOf(data(submitted).get("instanceId"));
        String instanceNo = String.valueOf(data(submitted).get("instanceNo"));
        assertNotNull(instanceNo);

        assertEquals(0L, total(queryLogs(instanceNo, null, 1, 10)), "审批通过前不应写回调日志");

        Map<String, Object> approved = approveByAdmin(instanceId);
        assertEquals(2, ((Number) data(approved).get("instanceStatus")).intValue(),
                "审批通过后应直接穿过 callback 到 end 完成：" + approved);
        assertInstanceEnded(instanceId);

        Map<String, Object> log = awaitLog(instanceNo, 1);
        assertEquals(1, intOf(log, "status"), "成功回调 status 应为 1");
        assertEquals(200, intOf(log, "response_code"), "成功回调 response_code 应为 200");
        assertEquals("{\"ok\":true}", log.get("response_body"), "应记录响应体");
        assertEquals("POST", log.get("method"));
        assertEquals("n_callback", log.get("node_code"));
        assertEquals("回调通知", log.get("node_name"));
        assertEquals("cb_ok_flow", log.get("flow_code"));
        assertEquals(instanceId, String.valueOf(log.get("instance_id")));
        assertEquals(0, intOf(log, "retry_count"), "首次发送成功 retry_count 应为 0");
        assertNull(log.get("error"), "成功记录 error 应为空");
        assertNull(log.get("next_retry_time"), "成功记录不应再有下次重试时间");

        // 请求体占位符：业务字段 + formData 字段 + 缺失字段为空串
        Map<String, Object> bodyJson = JsonUtils.parseMap(String.valueOf(log.get("request_body")));
        assertEquals(instanceNo, bodyJson.get("instanceNo"));
        assertEquals(instanceId, bodyJson.get("instanceId"));
        assertEquals(title, bodyJson.get("title"));
        assertEquals("cb_ok_flow", bodyJson.get("flowCode"));
        assertEquals("回调流程", bodyJson.get("flowName"));
        assertEquals("1001", bodyJson.get("initiatorId"));
        assertEquals("系统管理员", bodyJson.get("initiatorName"));
        assertEquals("1", bodyJson.get("deptId"));
        assertEquals("集团总部", bodyJson.get("deptName"));
        assertEquals("1", bodyJson.get("status"));
        assertEquals("n_callback", bodyJson.get("nodeCode"));
        assertEquals("回调通知", bodyJson.get("nodeName"));
        assertTrue(String.valueOf(bodyJson.get("timestamp")).matches("\\d{13}"),
                "timestamp 应为 13 位毫秒时间戳，实际：" + bodyJson.get("timestamp"));
        assertEquals("2", bodyJson.get("days"), "formData 数值字段应替换为文本");
        assertEquals("回调占位符用例", bodyJson.get("reason"), "formData 文本字段应替换");
        assertEquals("", bodyJson.get("missing"), "缺失的表单字段应替换为空串");
        assertEquals("done", bodyJson.get("step"));

        // 接收端原始请求：URL 占位符、请求体、自定义请求头
        Map<String, Object> received = lastReceived(OK_PATH);
        assertEquals("POST", received.get("method"));
        assertEquals("no=" + instanceNo + "&node=n_callback", received.get("query"),
                "URL 占位符应替换为实例单号与节点编码");
        assertEquals(String.valueOf(log.get("request_body")), received.get("body"),
                "接收端收到的请求体应与日志 request_body 一致");
        assertEquals("abc", received.get("xToken"), "自定义请求头 X-Token 应送达");

        // 不产生 callback 的待办 / 审批记录（只有审批节点那 1 条任务）
        assertEquals(0L, count("SELECT COUNT(*) FROM flow_task WHERE instance_id = ? AND node_code = 'n_callback'",
                Long.valueOf(instanceId)), "callback 节点不得生成 flow_task");
        assertEquals(0L, count("SELECT COUNT(*) FROM flow_record WHERE instance_id = ? AND node_code = 'n_callback'",
                Long.valueOf(instanceId)), "callback 节点默认不写 flow_record");
        assertEquals(1L, count("SELECT COUNT(*) FROM flow_task WHERE instance_id = ?", Long.valueOf(instanceId)),
                "整条流程只应有审批节点那 1 条任务");

        // 列表接口契约
        Map<String, Object> logsResp = queryLogs(instanceNo, Integer.valueOf(1), 1, 10);
        assertEquals(0, code(logsResp), "回调日志列表应成功：" + logsResp);
        Map<String, Object> page = data(logsResp);
        assertEquals(1L, ((Number) page.get("total")).longValue());
        assertEquals(1L, ((Number) page.get("pageNum")).longValue());
        assertEquals(10L, ((Number) page.get("pageSize")).longValue());
        List<Map<String, Object>> list = listData(page);
        assertEquals(1, list.size());
        Map<String, Object> item = list.get(0);
        assertTrue(item.get("id") instanceof String, "id 必须以字符串返回：" + item.get("id"));
        assertTrue(item.get("instanceId") instanceof String, "instanceId 必须以字符串返回：" + item.get("instanceId"));
        assertEquals(instanceId, item.get("instanceId"));
        assertEquals(instanceNo, item.get("instanceNo"));
        assertEquals("cb_ok_flow", item.get("flowCode"));
        assertEquals("n_callback", item.get("nodeCode"));
        assertEquals("回调通知", item.get("nodeName"));
        assertEquals(baseUrl() + "/ok?no=" + instanceNo + "&node=n_callback", item.get("url"),
                "日志 url 应为占位符替换后的地址");
        assertEquals("POST", item.get("method"));
        assertEquals(1, ((Number) item.get("status")).intValue());
        assertEquals(200, ((Number) item.get("responseCode")).intValue());
        assertEquals("{\"ok\":true}", item.get("responseBody"));
        assertNull(item.get("error"));
        assertEquals(0, ((Number) item.get("retryCount")).intValue());
        assertNotNull(item.get("createTime"), "列表应返回 createTime");
        assertNull(item.get("requestBody"), "列表不返回请求体");
        List<Map<String, Object>> filtered = listData(data(queryLogs(instanceNo, Integer.valueOf(2), 1, 10)));
        assertEquals(0, filtered.size(), "status=2 过滤不应返回成功记录");
    }

    /* ==================== 4) 失败回调不影响主流程 ==================== */

    @Test
    @Order(4)
    public void callbackFailureDoesNotBlockFlow() throws Exception {
        // 4.1 HTTP 500
        createAndPublish("cb_fail500_flow", callbackDsl("cb_fail500_flow",
                callbackNode(baseUrl() + "/fail", "POST", null, "{\"step\":\"done\"}", Integer.valueOf(5))));
        Map<String, Object> sub500 = submit("cb_fail500_flow", "回调500-" + System.nanoTime(), formData());
        assertEquals(0, code(sub500), "发起应成功：" + sub500);
        String iid500 = String.valueOf(data(sub500).get("instanceId"));
        String ino500 = String.valueOf(data(sub500).get("instanceNo"));
        Map<String, Object> approved500 = approveByAdmin(iid500);
        assertEquals(2, ((Number) data(approved500).get("instanceStatus")).intValue(),
                "回调返回 500 也必须继续流转到 end 完成：" + approved500);
        assertInstanceEnded(iid500);
        Map<String, Object> failed = awaitLog(ino500, 2);
        assertEquals(2, intOf(failed, "status"), "回调失败 status 应为 2");
        assertEquals(500, intOf(failed, "response_code"), "非 2xx 应记录 HTTP 状态码");
        assertEquals("HTTP 500", failed.get("error"), "error 应说明 HTTP 500");
        assertEquals(0, intOf(failed, "retry_count"), "首次失败 retry_count 应为 0");
        assertNotNull(failed.get("next_retry_time"), "失败后应排下一次重试时间（1 分钟后）");
        assertEquals(0L, count("SELECT COUNT(*) FROM flow_task WHERE instance_id = ? AND node_code = 'n_callback'",
                Long.valueOf(iid500)), "callback 失败也不得生成待办");

        // 4.2 指向不可达端口
        createAndPublish("cb_unreachable_flow", callbackDsl("cb_unreachable_flow",
                callbackNode("http://127.0.0.1:1/unreachable", "POST", null, "{}", Integer.valueOf(2))));
        Map<String, Object> subDown = submit("cb_unreachable_flow", "回调不可达-" + System.nanoTime(), formData());
        assertEquals(0, code(subDown), "发起应成功：" + subDown);
        String iidDown = String.valueOf(data(subDown).get("instanceId"));
        String inoDown = String.valueOf(data(subDown).get("instanceNo"));
        Map<String, Object> approvedDown = approveByAdmin(iidDown);
        assertEquals(2, ((Number) data(approvedDown).get("instanceStatus")).intValue(),
                "回调目标不可达也必须继续流转到 end 完成：" + approvedDown);
        assertInstanceEnded(iidDown);
        Map<String, Object> down = awaitLog(inoDown, 2);
        assertEquals(2, intOf(down, "status"), "连接异常 status 应为 2");
        assertNull(down.get("response_code"), "连接异常没有 HTTP 状态码");
        assertNotNull(down.get("error"), "连接异常 error 应非空");
        assertFalse(String.valueOf(down.get("error")).trim().isEmpty(), "连接异常 error 应非空");
        assertNotNull(down.get("next_retry_time"));

        // 列表：status=2 过滤 + created_time desc, id desc 排序（后发的不可达记录排在 500 记录前）
        Map<String, Object> page = data(queryLogs(null, Integer.valueOf(2), 1, 50));
        List<Map<String, Object>> list = listData(page);
        int idxDown = -1;
        int idx500 = -1;
        for (int i = 0; i < list.size(); i++) {
            if (inoDown.equals(list.get(i).get("instanceNo"))) {
                idxDown = i;
            }
            if (ino500.equals(list.get(i).get("instanceNo"))) {
                idx500 = i;
            }
        }
        assertTrue(idxDown >= 0 && idx500 >= 0, "status=2 列表应包含两条失败记录");
        assertTrue(idxDown < idx500, "列表应按 created_time desc, id desc 排序（后发的不可达记录在前）");
    }

    /* ==================== 5) 失败后由扫描器重试成功 ==================== */

    @Test
    @Order(5)
    public void failedCallbackIsRetriedByScannerAndSucceeds() throws Exception {
        createAndPublish("cb_retry_flow", callbackDsl("cb_retry_flow",
                callbackNode(baseUrl() + "/retry", "POST", "{\"X-Token\":\"retry-token\"}",
                        "{\"instanceNo\":\"${instanceNo}\"}", Integer.valueOf(5))));
        Map<String, Object> submitted = submit("cb_retry_flow", "回调重试-" + System.nanoTime(), formData());
        assertEquals(0, code(submitted), "发起应成功：" + submitted);
        String instanceId = String.valueOf(data(submitted).get("instanceId"));
        String instanceNo = String.valueOf(data(submitted).get("instanceNo"));
        approveByAdmin(instanceId);

        Map<String, Object> first = awaitLog(instanceNo, 2);
        assertEquals(500, intOf(first, "response_code"), "第 1 次请求接收端返回 500");
        assertEquals(0, intOf(first, "retry_count"), "首次失败 retry_count=0");

        // 真实退避是 1 分钟，测试把 next_retry_time 拨到过去并手工触发一次扫描
        Object logId = first.get("id");
        jdbcTemplate.update("UPDATE flow_callback_log SET next_retry_time = ? WHERE id = ?",
                Timestamp.valueOf(LocalDateTime.now().minusSeconds(5)), logId);
        int dispatched = scanner.scanOnce();
        assertTrue(dispatched >= 1, "扫描器应捞到到期的失败记录");

        Map<String, Object> second = awaitLog(instanceNo, 1);
        assertEquals(1, intOf(second, "status"), "第 1 次重试成功 status 应为 1");
        assertEquals(200, intOf(second, "response_code"));
        assertEquals(1, intOf(second, "retry_count"), "重试成功应记录实际重试次数 1");
        assertEquals("{\"retry\":\"ok\"}", second.get("response_body"));
        assertNull(second.get("error"));
        assertNull(second.get("next_retry_time"));

        List<Map<String, Object>> retryRequests = receivedFor(RETRY_PATH, instanceNo);
        assertEquals(2, retryRequests.size(), "接收端 /retry 应恰好收到 2 次请求（首次 500 + 重试 200）");
        assertEquals("retry-token", retryRequests.get(1).get("xToken"), "重试应原样携带 callbackHeaders");
        assertEquals(String.valueOf(second.get("request_body")), retryRequests.get(1).get("body"),
                "重试请求体与日志一致（占位符已替换）");
    }

    /* ==================== 6) 手工重放 ==================== */

    @Test
    @Order(6)
    public void replayEndpointResendsRequestAndUpdatesRecord() throws Exception {
        // 6.1 重放成功记录（/ok）：再发一次并回写 status=1、responseCode=200
        Long okId = jdbcTemplate.queryForObject("SELECT id FROM flow_callback_log WHERE url LIKE ? AND status = 1 "
                + "ORDER BY id DESC LIMIT 1", Long.class, "%" + OK_PATH + "%");
        assertNotNull(okId, "应已存在成功的 /ok 回调记录");
        int okBefore = receivedFor(OK_PATH, null).size();
        Map<String, Object> replayOk = postJson("/api/v1/callbacks/" + okId + "/replay", null);
        assertEquals(0, code(replayOk), "重放成功记录接口应成功：" + replayOk);
        Map<String, Object> okData = data(replayOk);
        assertEquals(1, ((Number) okData.get("status")).intValue(), "重放成功 status=1");
        assertEquals(200, ((Number) okData.get("responseCode")).intValue(), "重放成功 responseCode=200");
        assertEquals("{\"ok\":true}", okData.get("responseBody"));
        assertEquals(0, ((Number) okData.get("retryCount")).intValue());
        assertNull(okData.get("error"));
        assertEquals(okBefore + 1, receivedFor(OK_PATH, null).size(), "重放应真的再发一次 HTTP 请求");
        assertEquals(1, intOf(jdbcTemplate.queryForMap("SELECT * FROM flow_callback_log WHERE id = ?", okId), "status"));

        // 6.2 重放失败记录（/fail 仍返回 500）：接口本身 0，数据 status=2、responseCode=500、error 非空
        Long failId = jdbcTemplate.queryForObject("SELECT id FROM flow_callback_log WHERE url LIKE ? AND status = 2 "
                + "ORDER BY id DESC LIMIT 1", Long.class, "%" + FAIL_PATH + "%");
        assertNotNull(failId, "应已存在失败的 /fail 回调记录");
        Map<String, Object> replayFail = postJson("/api/v1/callbacks/" + failId + "/replay", null);
        assertEquals(0, code(replayFail), "重放失败记录接口本身应成功返回：" + replayFail);
        Map<String, Object> failData = data(replayFail);
        assertEquals(2, ((Number) failData.get("status")).intValue(), "重放仍失败 status=2");
        assertEquals(500, ((Number) failData.get("responseCode")).intValue(), "重放仍失败 responseCode=500");
        assertEquals("HTTP 500", failData.get("error"));
        assertEquals(0, ((Number) failData.get("retryCount")).intValue(), "重放失败后 retry_count 归零");
        assertNotNull(failData.get("nextRetryTime"), "重放失败后 1 分钟重新进入退避重试链");
        Map<String, Object> failRow = jdbcTemplate.queryForMap("SELECT * FROM flow_callback_log WHERE id = ?", failId);
        assertEquals(2, intOf(failRow, "status"));
        assertEquals(500, intOf(failRow, "response_code"));

        // 6.3 记录不存在 → 40400
        Map<String, Object> notFound = postJson("/api/v1/callbacks/999999999999999999/replay", null);
        assertEquals(40400, code(notFound), "不存在的回调日志重放应 40400：" + notFound);
    }

    /* ==================== 7) /test 辅助接口 ==================== */

    @Test
    @Order(7)
    public void testEndpointSendsAdHocRequest() throws Exception {
        int before = receivedFor(OK_PATH, null).size();
        Map<String, Object> req = new LinkedHashMap<String, Object>();
        req.put("url", baseUrl() + "/ok?from=adhoc");
        req.put("method", "POST");
        Map<String, String> headers = new LinkedHashMap<String, String>();
        headers.put("X-Token", "adhoc-token");
        req.put("headers", headers);
        req.put("body", "{\"hello\":\"callback\"}");
        Map<String, Object> resp = postJson("/api/v1/callbacks/test", req);
        assertEquals(0, code(resp), "/callbacks/test 应成功：" + resp);
        Map<String, Object> d = data(resp);
        assertEquals(Boolean.TRUE, d.get("success"));
        assertEquals(200, ((Number) d.get("responseCode")).intValue());
        assertEquals("{\"ok\":true}", d.get("responseBody"));
        assertNull(d.get("error"));
        assertEquals(before + 1, receivedFor(OK_PATH, null).size(), "辅助接口应真的发一次请求");
        Map<String, Object> last = lastReceived(OK_PATH);
        assertEquals("{\"hello\":\"callback\"}", last.get("body"));
        assertEquals("adhoc-token", last.get("xToken"));
        assertEquals("from=adhoc", last.get("query"));
        assertEquals(0L, count("SELECT COUNT(*) FROM flow_callback_log WHERE url LIKE '%from=adhoc%'"),
                "/callbacks/test 不落库");

        Map<String, Object> getReq = new LinkedHashMap<String, Object>();
        getReq.put("url", baseUrl() + "/ok?from=get");
        getReq.put("method", "GET");
        getReq.put("body", "ignored-for-get");
        Map<String, Object> getResp = postJson("/api/v1/callbacks/test", getReq);
        assertEquals(0, code(getResp), "GET 测试请求应成功：" + getResp);
        assertEquals(Boolean.TRUE, data(getResp).get("success"));
        Map<String, Object> lastGet = lastReceived(OK_PATH);
        assertEquals("GET", lastGet.get("method"));
        assertEquals("", lastGet.get("body"), "GET 必须忽略请求体");

        Map<String, Object> badReq = new LinkedHashMap<String, Object>();
        badReq.put("url", "ftp://127.0.0.1/x");
        Map<String, Object> badResp = postJson("/api/v1/callbacks/test", badReq);
        assertEquals(40001, code(badResp), "非法 url 应 40001：" + badResp);
    }

    /* ==================== 流程/日志构造辅助 ==================== */

    private static String baseUrl() {
        return "http://127.0.0.1:" + port;
    }

    /** start → approval(USER 1001) → callback(POST /ok，占位符齐全) → end。 */
    private String okFlowDsl() {
        String body = "{\"instanceNo\":\"${instanceNo}\",\"instanceId\":\"${instanceId}\","
                + "\"title\":\"${title}\",\"flowCode\":\"${flowCode}\",\"flowName\":\"${flowName}\","
                + "\"initiatorId\":\"${initiatorId}\",\"initiatorName\":\"${initiatorName}\","
                + "\"deptId\":\"${deptId}\",\"deptName\":\"${deptName}\",\"status\":\"${status}\","
                + "\"nodeCode\":\"${nodeCode}\",\"nodeName\":\"${nodeName}\","
                + "\"timestamp\":\"${timestamp}\",\"days\":\"${formData.days}\","
                + "\"reason\":\"${formData.reason}\",\"missing\":\"${formData.noSuchField}\","
                + "\"step\":\"done\"}";
        String node = callbackNode(baseUrl() + "/ok?no=${instanceNo}&node=${nodeCode}", "POST",
                "{\"X-Token\":\"abc\"}", body, Integer.valueOf(5));
        return callbackDsl("cb_ok_flow", node);
    }

    private String callbackDsl(String flowCode, String callbackNodeJson) {
        return "{\"flowCode\":\"" + flowCode + "\",\"startNode\":\"n_start\",\"nodes\":["
                + "{\"nodeCode\":\"n_start\",\"nodeType\":\"start\",\"nodeName\":\"开始\"},"
                + "{\"nodeCode\":\"n_approval\",\"nodeType\":\"approval\",\"nodeName\":\"主管审批\","
                + "\"approverRule\":{\"ruleType\":\"USER\",\"values\":[\"1001\"]},\"signMode\":\"ANY\"},"
                + callbackNodeJson + ","
                + "{\"nodeCode\":\"n_end\",\"nodeType\":\"end\",\"nodeName\":\"结束\"}],"
                + "\"edges\":["
                + "{\"edgeType\":\"normal\",\"from\":\"n_start\",\"to\":\"n_approval\"},"
                + "{\"edgeType\":\"normal\",\"from\":\"n_approval\",\"to\":\"n_callback\"},"
                + "{\"edgeType\":\"normal\",\"from\":\"n_callback\",\"to\":\"n_end\"}]}";
    }

    private String callbackNode(String url, String method, String headersJson, String body, Integer timeout) {
        StringBuilder sb = new StringBuilder("{\"nodeCode\":\"n_callback\",\"nodeType\":\"callback\",\"nodeName\":\"回调通知\"");
        if (url != null) {
            sb.append(",\"callbackUrl\":").append(JsonUtils.toJson(url));
        }
        if (method != null) {
            sb.append(",\"callbackMethod\":").append(JsonUtils.toJson(method));
        }
        if (headersJson != null) {
            sb.append(",\"callbackHeaders\":").append(JsonUtils.toJson(headersJson));
        }
        if (body != null) {
            sb.append(",\"callbackBody\":").append(JsonUtils.toJson(body));
        }
        if (timeout != null) {
            sb.append(",\"callbackTimeoutSeconds\":").append(timeout.intValue());
        }
        sb.append("}");
        return sb.toString();
    }

    private Map<String, Object> formData() {
        Map<String, Object> formData = new LinkedHashMap<String, Object>();
        formData.put("leaveType", "annual");
        formData.put("startDate", "2026-12-16");
        formData.put("endDate", "2026-12-18");
        formData.put("days", Integer.valueOf(2));
        formData.put("reason", "回调占位符用例");
        return formData;
    }

    /* ==================== HTTP / MockMvc 辅助 ==================== */

    private Map<String, Object> createFlow(String flowCode, String nodeJson) throws Exception {
        Map<String, Object> req = new LinkedHashMap<String, Object>();
        req.put("flowCode", flowCode);
        req.put("flowName", "回调流程");
        req.put("category", "人事");
        req.put("formCode", "leave_form");
        req.put("nodeJson", nodeJson);
        req.put("allowWithdraw", Integer.valueOf(1));
        return postJson("/api/v1/flows", req);
    }

    private void createAndPublish(String flowCode, String nodeJson) throws Exception {
        Map<String, Object> created = createFlow(flowCode, nodeJson);
        assertEquals(0, code(created), "创建流程应成功：" + created);
        Map<String, Object> published = publish(flowId(created));
        assertEquals(0, code(published), "发布流程应成功：" + published);
    }

    private Map<String, Object> publish(String flowId) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/flows/" + flowId + "/publish")
                .header("Authorization", token())).andReturn();
        return body(result);
    }

    private Map<String, Object> submit(String flowCode, String title, Map<String, Object> formData) throws Exception {
        Map<String, Object> req = new LinkedHashMap<String, Object>();
        req.put("flowCode", flowCode);
        req.put("title", title);
        req.put("formData", formData);
        return postJson("/api/v1/instances", req);
    }

    /** 审批通过实例当前待办（USER 1001 节点，admin=1001 走 BR-08 兜底指派给自己）。 */
    private Map<String, Object> approveByAdmin(String instanceId) throws Exception {
        Long taskId = jdbcTemplate.queryForObject("SELECT id FROM flow_task WHERE instance_id = ? "
                + "AND node_code = 'n_approval' AND task_status = 0", Long.class, Long.valueOf(instanceId));
        assertNotNull(taskId, "应存在审批节点的待办任务");
        Map<String, Object> req = new LinkedHashMap<String, Object>();
        req.put("opinion", "同意");
        Map<String, Object> resp = postJson("/api/v1/tasks/" + taskId + "/approve", req);
        assertEquals(0, code(resp), "admin 同意应成功：" + resp);
        return resp;
    }

    private void assertInstanceEnded(String instanceId) throws Exception {
        Map<String, Object> instance = awaitInstance(instanceId, 2);
        assertEquals(2, intOf(instance, "status"), "流程应已通过结束（status=2）");
        assertEquals("n_end", instance.get("current_node_code"), "流程当前节点应为 n_end");
    }

    private Map<String, Object> awaitInstance(String instanceId, int expectedStatus) throws Exception {
        Map<String, Object> row = null;
        for (int i = 0; i < 80; i++) {
            row = jdbcTemplate.queryForMap("SELECT * FROM flow_instance WHERE id = ?", Long.valueOf(instanceId));
            if (intOf(row, "status") == expectedStatus) {
                return row;
            }
            Thread.sleep(100L);
        }
        return row;
    }

    private Map<String, Object> awaitLog(String instanceNo, int expectedStatus) throws Exception {
        Map<String, Object> row = null;
        for (int i = 0; i < 100; i++) {
            List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                    "SELECT * FROM flow_callback_log WHERE instance_no = ? ORDER BY id DESC LIMIT 1", instanceNo);
            if (!rows.isEmpty()) {
                row = rows.get(0);
                if (intOf(row, "status") == expectedStatus
                        && (expectedStatus != 2 || (row.get("error") != null
                        && !String.valueOf(row.get("error")).trim().isEmpty()))) {
                    return row;
                }
            }
            Thread.sleep(100L);
        }
        throw new AssertionError("等待回调日志 status=" + expectedStatus + " 超时，instanceNo=" + instanceNo
                + " 最后记录=" + row);
    }

    private Map<String, Object> queryLogs(String instanceNo, Integer status, long pageNum, long pageSize)
            throws Exception {
        MockHttpServletRequestBuilder builder = get("/api/v1/callbacks").header("Authorization", token())
                .param("pageNum", String.valueOf(pageNum)).param("pageSize", String.valueOf(pageSize));
        if (instanceNo != null) {
            builder.param("instanceNo", instanceNo);
        }
        if (status != null) {
            builder.param("status", String.valueOf(status));
        }
        return body(mockMvc.perform(builder).andReturn());
    }

    private Map<String, Object> postJson(String path, Object payload) throws Exception {
        MockHttpServletRequestBuilder builder = post(path).header("Authorization", token());
        if (payload != null) {
            builder.contentType(MediaType.APPLICATION_JSON).content(JsonUtils.toJson(payload));
        }
        return body(mockMvc.perform(builder).andReturn());
    }

    private String token() {
        return "Bearer " + tokenService.issue(Long.valueOf(ADMIN), "admin");
    }

    private Map<String, Object> body(MvcResult result) throws Exception {
        String content = result.getResponse().getContentAsString();
        assertNotNull(content, "响应体不应为空");
        assertFalse(content.trim().isEmpty(), "响应体不应为空");
        return JsonUtils.parseMap(content);
    }

    private int code(Map<String, Object> resp) {
        return ((Number) resp.get("code")).intValue();
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> data(Map<String, Object> resp) {
        return (Map<String, Object>) resp.get("data");
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> listData(Map<String, Object> data) {
        return (List<Map<String, Object>>) data.get("list");
    }

    private long total(Map<String, Object> resp) {
        return ((Number) data(resp).get("total")).longValue();
    }

    private String flowId(Map<String, Object> created) {
        return String.valueOf(data(created).get("id"));
    }

    private long count(String sql, Object... args) {
        Long value = jdbcTemplate.queryForObject(sql, Long.class, args);
        return value == null ? 0L : value.longValue();
    }

    /** 大小写无关取列值（H2 DATABASE_TO_UPPER=FALSE 下 queryForMap 的 key 为小写）。 */
    private static Object col(Map<String, Object> row, String column) {
        if (row == null) {
            return null;
        }
        for (Map.Entry<String, Object> entry : row.entrySet()) {
            if (entry.getKey() != null && entry.getKey().equalsIgnoreCase(column)) {
                return entry.getValue();
            }
        }
        return null;
    }

    private static int intOf(Map<String, Object> row, String column) {
        Object value = col(row, column);
        return value == null ? -1 : ((Number) value).intValue();
    }

    /* ==================== 接收端辅助 ==================== */

    private static String readBody(HttpExchange exchange) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        InputStream input = exchange.getRequestBody();
        byte[] buffer = new byte[1024];
        int read;
        while ((read = input.read(buffer)) != -1) {
            out.write(buffer, 0, read);
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    private static void capture(HttpExchange exchange, String body) {
        Map<String, Object> record = new LinkedHashMap<String, Object>();
        record.put("path", exchange.getRequestURI().getPath());
        record.put("query", exchange.getRequestURI().getRawQuery());
        record.put("method", exchange.getRequestMethod());
        record.put("body", body);
        record.put("xToken", exchange.getRequestHeaders().getFirst("X-Token"));
        RECEIVED.add(record);
    }

    private static void respond(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json;charset=UTF-8");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    /** 某一 path 的接收记录；instanceNo 非空时只取 body 含该单号的请求（按到达顺序）。 */
    private static List<Map<String, Object>> receivedFor(String path, String instanceNo) {
        List<Map<String, Object>> result = new ArrayList<Map<String, Object>>();
        synchronized (RECEIVED) {
            for (Map<String, Object> record : RECEIVED) {
                if (!path.equals(record.get("path"))) {
                    continue;
                }
                if (instanceNo != null && !String.valueOf(record.get("body")).contains(instanceNo)) {
                    continue;
                }
                result.add(record);
            }
        }
        return result;
    }

    private static Map<String, Object> lastReceived(String path) {
        Map<String, Object> last = null;
        synchronized (RECEIVED) {
            for (Map<String, Object> record : RECEIVED) {
                if (path.equals(record.get("path"))) {
                    last = record;
                }
            }
        }
        assertNotNull(last, "接收端应收到 " + path + " 的请求");
        return last;
    }
}
