package com.ac.message;

import com.ac.common.security.TokenService;
import com.ac.common.util.JsonUtils;
import com.ac.flow.instance.entity.FlowInstance;
import com.ac.flow.instance.mapper.FlowInstanceMapper;
import com.ac.message.service.MessageService;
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
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * 消息中心 / 站内信契约测试（真实 Spring 上下文 + 真实 H2 + 真实鉴权拦截器，全部走 HTTP）。
 *
 * <p>覆盖：</p>
 * 1) 端到端：wang.fang 提交流程 → 处理人 zhang.lei 收到 TODO、抄送人 zhao.min 收到 CC →
 *    zhang.lei 同意 → 发起人 wang.fang 收到 RESULT（已通过），并校验 unreadCount 变化与字段契约（id 为字符串等）；
 * 2) 列表筛选：msgType / readFlag / keyword（title 或 content）/ 分页；
 * 3) 置已读：仅本人（他人 40300、不存在 40400）、幂等（已读再调成功）、未读数下降；
 * 4) 全部已读：updated=此前未读数、只改自己的、再调 updated=0；
 * 5) 逻辑删除：仅本人（40300 / 40400），删除后列表不可见、再读/再删 40400；
 * 6) 终态 RESULT：拒绝（已拒绝）、撤回（已撤销）、终止（已终止），并按 create_time desc 排序；
 * 7) 超时：超时扫描写 REMIND 时给当前处理人发 URGE，重复扫描不重复发；AUTO_APPROVE 自动通过后发起人收到 RESULT（已通过）；
 * 8) 去重：同一 (user, msg_type, instance_id) 未读同标题不重复插入；已读后可再次提醒；生成异常不抛出（best-effort）；
 * 9) 未登录 → 40100。
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:ac_message_center_test;MODE=MySQL;DATABASE_TO_UPPER=FALSE;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "app.task.timeout.sched.enabled=false"
})
@AutoConfigureMockMvc
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class MessageCenterApiTest {

    private static final long ADMIN = 1001L;
    private static final long ZHANG_LEI = 1002L;
    private static final long WANG_FANG = 1004L;
    private static final long ZHAO_MIN = 1005L;

    private static final AtomicLong CONFIG_ID = new AtomicLong(910000000000000000L);

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private TokenService tokenService;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private MessageService messageService;

    @Autowired
    private FlowInstanceMapper flowInstanceMapper;

    /** 提交 → 处理人 TODO → 抄送人 CC → 同意 → 发起人 RESULT，并校验未读数变化。 */
    @Test
    @Order(1)
    void submitApproveGeneratesTodoCcAndResultMessages() throws Exception {
        String title = "消息端到端-" + System.nanoTime();
        long zhangBefore = unread(ZHANG_LEI);
        long wangBefore = unread(WANG_FANG);
        long zhaoBefore = unread(ZHAO_MIN);

        Map<String, Object> submitted = submitLeave(WANG_FANG, title, 2, single("1005"));
        String instanceId = String.valueOf(submitted.get("instanceId"));
        String instanceNo = String.valueOf(submitted.get("instanceNo"));
        assertNotNull(instanceNo);

        assertEquals(zhangBefore + 1L, unread(ZHANG_LEI), "提交后处理人未读数必须 +1");
        assertEquals(wangBefore, unread(WANG_FANG), "提交本身不给发起人发消息");
        assertEquals(zhaoBefore + 1L, unread(ZHAO_MIN), "提交后抄送人未读数必须 +1");

        // 处理人：TODO
        Map<String, Object> todoPage = messages(ZHANG_LEI, params("keyword", title, "msgType", "TODO"));
        assertEquals(1L, total(todoPage), "处理人应恰好 1 条待办提醒：" + todoPage);
        Map<String, Object> todo = list(todoPage).get(0);
        assertTrue(todo.get("id") instanceof String, "id 必须以字符串返回：" + todo);
        assertEquals("待办提醒：" + title, todo.get("title"));
        assertEquals("TODO", todo.get("msgType"));
        assertEquals(instanceId, String.valueOf(todo.get("instanceId")), "instanceId 必须字符串且与实例一致");
        assertEquals(instanceNo, todo.get("instanceNo"));
        assertEquals(0, ((Number) todo.get("readFlag")).intValue());
        assertNotNull(todo.get("createTime"), "createTime 不能为空");
        assertTrue(String.valueOf(todo.get("content")).startsWith("您有一条新的审批待办："),
                "TODO content 必须为 您有一条新的审批待办：{nodeName}：" + todo.get("content"));
        assertTrue(String.valueOf(todo.get("content")).contains("直属主管审批"),
                "TODO content 应包含节点名称：" + todo.get("content"));

        // 抄送人：CC
        Map<String, Object> ccPage = messages(ZHAO_MIN, params("keyword", title, "msgType", "CC"));
        assertEquals(1L, total(ccPage), "抄送人应恰好 1 条抄送知会：" + ccPage);
        Map<String, Object> cc = list(ccPage).get(0);
        assertEquals("抄送知会：" + title, cc.get("title"));
        assertEquals(instanceId, String.valueOf(cc.get("instanceId")));
        assertEquals(0, ((Number) cc.get("readFlag")).intValue());

        // 处理人同意 → 发起人 RESULT（已通过）
        String taskId = String.valueOf(onlyTodo(ZHANG_LEI, title).get("taskId"));
        Map<String, Object> approved = postJson("/api/v1/tasks/" + taskId + "/approve", ZHANG_LEI,
                single("opinion", "同意"));
        assertEquals(0, code(approved), "同意应成功：" + approved);
        assertEquals(wangBefore + 1L, unread(WANG_FANG), "审批通过后发起人未读数必须 +1");

        Map<String, Object> resultPage = messages(WANG_FANG, params("keyword", title, "msgType", "RESULT"));
        assertEquals(1L, total(resultPage), "发起人应恰好 1 条审批结果：" + resultPage);
        Map<String, Object> result = list(resultPage).get(0);
        assertEquals("审批结果：" + title + "（已通过）", result.get("title"));
        assertEquals(instanceId, String.valueOf(result.get("instanceId")));
        assertEquals(instanceNo, result.get("instanceNo"));
        assertTrue(String.valueOf(result.get("content")).contains(instanceNo),
                "RESULT content 应带实例编号：" + result.get("content"));
    }

    /** 列表筛选：msgType / readFlag / keyword（title 与 content 都能匹配）/ 分页字段。 */
    @Test
    @Order(2)
    void messageListSupportsFiltersKeywordAndPaging() throws Exception {
        String title = "消息列表-" + System.nanoTime();
        Map<String, Object> submitted = submitLeave(WANG_FANG, title, 2, single("1005"));
        String instanceNo = String.valueOf(submitted.get("instanceNo"));

        assertEquals(1L, total(messages(ZHANG_LEI, params("keyword", title))), "keyword 应匹配标题");
        assertEquals(1L, total(messages(ZHANG_LEI, params("keyword", title, "msgType", "TODO"))));
        assertEquals(0L, total(messages(ZHANG_LEI, params("keyword", title, "msgType", "CC"))),
                "msgType 过滤必须生效");
        assertEquals(0L, total(messages(ZHANG_LEI, params("keyword", title, "readFlag", "1"))),
                "新消息 readFlag 必须为 0");
        assertEquals(1L, total(messages(ZHANG_LEI, params("keyword", title, "readFlag", "0"))));
        assertEquals(0L, total(messages(ZHANG_LEI, params("keyword", "不存在-" + System.nanoTime()))),
                "keyword 不匹配时必须为空");

        Map<String, Object> page = messages(ZHANG_LEI,
                params("keyword", title, "pageNum", "1", "pageSize", "1"));
        assertEquals(1L, total(page), "pageSize=1 时 total 仍是总条数");
        assertEquals(1L, Math.round(((Number) page.get("pageNum")).doubleValue()), "pageNum 回显 1");
        assertEquals(1L, Math.round(((Number) page.get("pageSize")).doubleValue()), "pageSize 回显 1");
        assertEquals(1, list(page).size(), "本页只返回 1 条");

        // keyword 匹配 content：RESULT 的 content 带实例编号，标题不含实例编号
        Map<String, Object> withdrawn = submitAndWithdraw(WANG_FANG, title + "-content");
        String withdrewInstanceNo = String.valueOf(withdrawn.get("instanceNo"));
        assertEquals(1L, total(messages(WANG_FANG, params("keyword", withdrewInstanceNo, "msgType", "RESULT"))),
                "keyword 应能匹配 content（实例编号只出现在 RESULT 内容里）");
        assertEquals(1L, total(messages(ZHAO_MIN, params("keyword", title, "msgType", "CC"))),
                "CC 消息应被标题匹配到");
        assertEquals(instanceNo, list(messages(ZHAO_MIN, params("keyword", title))).get(0).get("instanceNo"));
    }

    /** 置已读：越权 40300、不存在 40400、本人成功且幂等、未读数下降。 */
    @Test
    @Order(3)
    void markReadChecksOwnershipIsIdempotentAndUpdatesUnreadCount() throws Exception {
        String title = "消息已读-" + System.nanoTime();
        Map<String, Object> submitted = submitLeave(WANG_FANG, title, 2, null);
        assertNotNull(submitted);
        String msgId = String.valueOf(list(messages(ZHANG_LEI,
                params("keyword", title, "msgType", "TODO"))).get(0).get("id"));
        long before = unread(ZHANG_LEI);
        assertTrue(before >= 1L);

        Map<String, Object> forbidden = postEmpty("/api/v1/messages/" + msgId + "/read", ZHAO_MIN);
        assertEquals(40300, code(forbidden), "置已读他人消息必须 40300：" + forbidden);
        Map<String, Object> notFound = postEmpty("/api/v1/messages/999999999999/read", ZHANG_LEI);
        assertEquals(40400, code(notFound), "不存在消息必须 40400：" + notFound);
        assertEquals(before, unread(ZHANG_LEI), "失败请求不能改变未读数");

        Map<String, Object> first = postEmpty("/api/v1/messages/" + msgId + "/read", ZHANG_LEI);
        assertEquals(0, code(first), "本人置已读应成功：" + first);
        assertNull(first.get("data"), "置已读 data 为 null");
        assertEquals(before - 1L, unread(ZHANG_LEI), "置已读后未读数必须 -1");

        Map<String, Object> second = postEmpty("/api/v1/messages/" + msgId + "/read", ZHANG_LEI);
        assertEquals(0, code(second), "已读再调必须幂等成功：" + second);
        assertEquals(before - 1L, unread(ZHANG_LEI), "重复置已读不得再次扣减未读数");

        Map<String, Object> readPage = messages(ZHANG_LEI,
                params("keyword", title, "msgType", "TODO", "readFlag", "1"));
        assertEquals(1L, total(readPage), "消息应变为已读");
        assertEquals(1, ((Number) list(readPage).get(0).get("readFlag")).intValue());
    }

    /** 全部已读：updated=此前本人未读数，只改自己的；再调 updated=0。 */
    @Test
    @Order(4)
    void readAllMarksOnlyMyUnreadMessages() throws Exception {
        String titleA = "消息全读A-" + System.nanoTime();
        String titleB = "消息全读B-" + System.nanoTime();
        submitLeave(WANG_FANG, titleA, 2, single("1005"));
        submitLeave(WANG_FANG, titleB, 2, single("1005"));

        long zhangBefore = unread(ZHANG_LEI);
        long zhaoBefore = unread(ZHAO_MIN);
        assertTrue(zhangBefore >= 2L, "本用例后处理人未读数至少 2");
        assertTrue(zhaoBefore >= 2L, "本用例后抄送人未读数至少 2");

        Map<String, Object> resp = postEmpty("/api/v1/messages/read-all", ZHANG_LEI);
        assertEquals(0, code(resp), "全部已读应成功：" + resp);
        assertEquals(zhangBefore, ((Number) data(resp).get("updated")).longValue(),
                "updated 必须等于此前本人未读数");
        assertEquals(0L, unread(ZHANG_LEI), "全部已读后本人未读数必须为 0");
        assertEquals(zhaoBefore, unread(ZHAO_MIN), "全部已读不得影响他人未读");
        assertEquals(0L, total(messages(ZHANG_LEI, params("readFlag", "0"))),
                "本人未读列表必须为空");

        Map<String, Object> again = postEmpty("/api/v1/messages/read-all", ZHANG_LEI);
        assertEquals(0, code(again));
        assertEquals(0, ((Number) data(again).get("updated")).intValue(), "再次全部已读 updated 必须为 0");
    }

    /** 逻辑删除：仅本人；删除后列表不可见，再读/再删 40400。 */
    @Test
    @Order(5)
    void deleteMessageIsSoftAndOwnershipChecked() throws Exception {
        String title = "消息删除-" + System.nanoTime();
        submitLeave(WANG_FANG, title, 2, null);
        Map<String, Object> page = messages(ZHANG_LEI, params("keyword", title, "msgType", "TODO"));
        assertEquals(1L, total(page));
        String msgId = String.valueOf(list(page).get(0).get("id"));
        long before = unread(ZHANG_LEI);

        Map<String, Object> forbidden = deleteJson("/api/v1/messages/" + msgId, ZHAO_MIN);
        assertEquals(40300, code(forbidden), "删除他人消息必须 40300：" + forbidden);
        Map<String, Object> notFound = deleteJson("/api/v1/messages/999999999999", ZHANG_LEI);
        assertEquals(40400, code(notFound), "删除不存在消息必须 40400：" + notFound);
        assertEquals(before, unread(ZHANG_LEI), "失败删除不得改变未读数");

        Map<String, Object> ok = deleteJson("/api/v1/messages/" + msgId, ZHANG_LEI);
        assertEquals(0, code(ok), "本人删除应成功：" + ok);
        assertNull(ok.get("data"), "删除 data 为 null");
        assertEquals(before - 1L, unread(ZHANG_LEI), "逻辑删除后未读数必须 -1");
        assertEquals(0L, total(messages(ZHANG_LEI, params("keyword", title))), "逻辑删除后列表不可见");

        assertEquals(40400, code(deleteJson("/api/v1/messages/" + msgId, ZHANG_LEI)), "再删必须 40400");
        assertEquals(40400, code(postEmpty("/api/v1/messages/" + msgId + "/read", ZHANG_LEI)),
                "删除后再读必须 40400");
    }

    /** 终态 RESULT：拒绝 / 撤回 / 终止，并按 create_time desc（同秒按 id desc）倒序。 */
    @Test
    @Order(6)
    void rejectWithdrawTerminateProduceResultMessagesInOrder() throws Exception {
        String prefix = "终态结果-" + System.nanoTime() + "-";

        String rejectTitle = prefix + "拒绝";
        Map<String, Object> rejectSubmit = submitLeave(WANG_FANG, rejectTitle, 2, null);
        String rejectInstanceId = String.valueOf(rejectSubmit.get("instanceId"));
        String rejectTaskId = String.valueOf(onlyTodo(ZHANG_LEI, rejectTitle).get("taskId"));
        Map<String, Object> rejected = postJson("/api/v1/tasks/" + rejectTaskId + "/reject", ZHANG_LEI,
                single("opinion", "不同意"));
        assertEquals(0, code(rejected), "拒绝应成功：" + rejected);
        assertEquals(1L, total(messages(WANG_FANG,
                        params("keyword", rejectTitle, "msgType", "RESULT"))));
        assertEquals("审批结果：" + rejectTitle + "（已拒绝）",
                list(messages(WANG_FANG, params("keyword", rejectTitle, "msgType", "RESULT")))
                        .get(0).get("title"));

        String withdrawTitle = prefix + "撤销";
        Map<String, Object> withdrawSubmit = submitLeave(WANG_FANG, withdrawTitle, 2, null);
        String withdrawInstanceId = String.valueOf(withdrawSubmit.get("instanceId"));
        Map<String, Object> withdrawn = postEmpty("/api/v1/instances/" + withdrawInstanceId + "/withdraw",
                WANG_FANG);
        assertEquals(0, code(withdrawn), "撤回应成功：" + withdrawn);
        Map<String, Object> withdrawPage = messages(WANG_FANG,
                params("keyword", withdrawTitle, "msgType", "RESULT"));
        assertEquals(1L, total(withdrawPage));
        assertEquals("审批结果：" + withdrawTitle + "（已撤销）", list(withdrawPage).get(0).get("title"));

        String terminateTitle = prefix + "终止";
        Map<String, Object> terminateSubmit = submitLeave(WANG_FANG, terminateTitle, 2, null);
        String terminateInstanceId = String.valueOf(terminateSubmit.get("instanceId"));
        Map<String, Object> terminated = postJson("/api/v1/instances/" + terminateInstanceId + "/terminate",
                ADMIN, single("reason", "测试终止"));
        assertEquals(0, code(terminated), "终止应成功：" + terminated);
        Map<String, Object> terminatePage = messages(WANG_FANG,
                params("keyword", terminateTitle, "msgType", "RESULT"));
        assertEquals(1L, total(terminatePage));
        assertEquals("审批结果：" + terminateTitle + "（已终止）", list(terminatePage).get(0).get("title"));

        // 同一发起人的 3 条 RESULT 按 create_time desc, id desc 倒序：终止 → 撤销 → 拒绝
        Map<String, Object> page = messages(WANG_FANG, params("keyword", prefix, "msgType", "RESULT"));
        assertEquals(3L, total(page), "应恰好 3 条终态结果：" + page);
        List<Map<String, Object>> items = list(page);
        assertEquals("审批结果：" + terminateTitle + "（已终止）", items.get(0).get("title"),
                "最新一条（终止）必须排在最前");
        assertEquals("审批结果：" + withdrawTitle + "（已撤销）", items.get(1).get("title"));
        assertEquals("审批结果：" + rejectTitle + "（已拒绝）", items.get(2).get("title"));
        assertNotNull(rejectInstanceId);
    }

    /** 超时：URGE 只发一次；AUTO_APPROVE 自动通过后发起人收到 RESULT（已通过）。 */
    @Test
    @Order(7)
    void timeoutScanSendsUrgeOnceAndAutoApproveSendsResult() throws Exception {
        setConfig("task.timeout.remind.enabled", "true");
        setConfig("task.timeout.action", "NONE");
        setConfig("task.timeout.auto.hours", "72");

        String urgeTitle = "超时提醒消息-" + System.nanoTime();
        submitLeave(WANG_FANG, urgeTitle, 2, null);
        String taskId = String.valueOf(onlyTodo(ZHANG_LEI, urgeTitle).get("taskId"));
        makeOverdue(taskId, 100);

        Map<String, Object> scan = postEmpty("/api/v1/tasks/timeout/scan", ADMIN);
        assertEquals(0, code(scan), "超时扫描应成功：" + scan);
        assertTrue(((Number) data(scan).get("reminded")).intValue() >= 1, "必须写超时提醒：" + scan);

        Map<String, Object> urgePage = messages(ZHANG_LEI, params("keyword", urgeTitle, "msgType", "URGE"));
        assertEquals(1L, total(urgePage), "当前处理人应恰好 1 条超时提醒：" + urgePage);
        Map<String, Object> urge = list(urgePage).get(0);
        assertEquals("超时提醒：" + urgeTitle, urge.get("title"));
        assertTrue(String.valueOf(urge.get("content")).contains("直属主管审批"),
                "URGE content 应包含节点名称：" + urge.get("content"));

        Map<String, Object> scanAgain = postEmpty("/api/v1/tasks/timeout/scan", ADMIN);
        assertEquals(0, code(scanAgain));
        assertEquals(1L, total(messages(ZHANG_LEI, params("keyword", urgeTitle, "msgType", "URGE"))),
                "同一任务重复扫描不得重复发超时提醒");

        // 清理：处理人同意
        assertEquals(0, code(postJson("/api/v1/tasks/" + taskId + "/approve", ZHANG_LEI,
                single("opinion", "同意"))));

        // AUTO_APPROVE：系统超时自动通过后，发起人收到 RESULT（已通过）
        setConfig("task.timeout.action", "AUTO_APPROVE");
        String autoTitle = "超时自动通过消息-" + System.nanoTime();
        submitLeave(WANG_FANG, autoTitle, 2, null);
        String autoTaskId = String.valueOf(onlyTodo(ZHANG_LEI, autoTitle).get("taskId"));
        makeOverdue(autoTaskId, 100);

        Map<String, Object> autoScan = postEmpty("/api/v1/tasks/timeout/scan", ADMIN);
        assertEquals(0, code(autoScan), "自动通过扫描应成功：" + autoScan);
        assertTrue(((Number) data(autoScan).get("autoApproved")).intValue() >= 1,
                "必须触发自动通过：" + autoScan);

        Map<String, Object> resultPage = messages(WANG_FANG, params("keyword", autoTitle, "msgType", "RESULT"));
        assertEquals(1L, total(resultPage), "系统超时自动通过后发起人必须收到审批结果：" + resultPage);
        Map<String, Object> result = list(resultPage).get(0);
        assertEquals("审批结果：" + autoTitle + "（已通过）", result.get("title"));
        assertTrue(String.valueOf(result.get("content")).contains("已通过"));
    }

    /** 去重：未读同标题不重复插入；已读后可再次提醒；best-effort 生成失败不抛出。 */
    @Test
    @Order(8)
    void duplicateUnreadTodoIsDeduplicatedAndReadAllowsReminderAgain() throws Exception {
        String title = "消息去重-" + System.nanoTime();
        Map<String, Object> submitted = submitLeave(WANG_FANG, title, 2, null);
        String instanceId = String.valueOf(submitted.get("instanceId"));
        FlowInstance instance = flowInstanceMapper.selectById(Long.valueOf(instanceId));
        assertNotNull(instance);

        // 模拟同一实例再次触发待办提醒（例如转办/加签/退回）：未读同标题已存在 → 不重复插入
        messageService.sendTodo(instance, "直属主管审批", Long.valueOf(ZHANG_LEI));
        messageService.sendTodo(instance, "直属主管审批", Long.valueOf(ZHANG_LEI));
        assertEquals(1L, total(messages(ZHANG_LEI, params("keyword", title, "msgType", "TODO"))),
                "未读同标题消息不得重复插入");

        // 已读后不再命中去重 → 允许再次提醒
        String msgId = String.valueOf(list(messages(ZHANG_LEI,
                params("keyword", title, "msgType", "TODO", "readFlag", "0"))).get(0).get("id"));
        assertEquals(0, code(postEmpty("/api/v1/messages/" + msgId + "/read", ZHANG_LEI)));
        messageService.sendTodo(instance, "直属主管审批", Long.valueOf(ZHANG_LEI));
        assertEquals(2L, total(messages(ZHANG_LEI, params("keyword", title, "msgType", "TODO"))),
                "已读后再次提醒应新增一条");
        assertEquals(1L, total(messages(ZHANG_LEI,
                params("keyword", title, "msgType", "TODO", "readFlag", "0"))), "新增的那条仍未读");

        // best-effort：非法入参 / 空实例只打 WARN 不抛异常
        assertDoesNotThrow(() -> messageService.sendTodo(null, "x", Long.valueOf(ZHANG_LEI)));
        assertDoesNotThrow(() -> messageService.sendCc(null, "x", Long.valueOf(ZHANG_LEI)));
        assertDoesNotThrow(() -> messageService.sendResult(null, 2));
        assertDoesNotThrow(() -> messageService.sendUrge(null, "x", Long.valueOf(ZHANG_LEI)));
        assertDoesNotThrow(() -> messageService.sendTodo(instance, "直属主管审批", null));
    }

    /** 未登录访问消息接口 → 40100。 */
    @Test
    @Order(9)
    void unauthenticatedMessageAccessIsRejected() throws Exception {
        MvcResult listResult = mockMvc.perform(get("/api/v1/messages")).andReturn();
        assertEquals(40100, code(JsonUtils.parseMap(listResult.getResponse().getContentAsString())),
                "未登录查消息必须 40100");
        MvcResult countResult = mockMvc.perform(get("/api/v1/messages/count")).andReturn();
        assertEquals(40100, code(JsonUtils.parseMap(countResult.getResponse().getContentAsString())),
                "未登录查未读数必须 40100");
    }

    // ==================== 测试辅助 ====================

    private Map<String, Object> submitLeave(long initiatorId, String title, int days, List<String> ccUsers)
            throws Exception {
        Map<String, Object> formData = new LinkedHashMap<String, Object>();
        formData.put("leaveType", "annual");
        formData.put("startDate", "2026-12-15");
        formData.put("endDate", "2026-12-16");
        formData.put("days", Integer.valueOf(days));
        formData.put("reason", "消息中心契约用例");
        Map<String, Object> req = new LinkedHashMap<String, Object>();
        req.put("flowCode", "leave_flow");
        req.put("title", title);
        req.put("formData", formData);
        if (ccUsers != null && !ccUsers.isEmpty()) {
            req.put("ccUsers", ccUsers);
        }
        Map<String, Object> resp = postJson("/api/v1/instances", initiatorId, req);
        assertEquals(0, code(resp), "发起应成功：" + resp);
        return data(resp);
    }

    /** 发起后立即撤回，返回发起响应 data（用于生成 RESULT 已撤销）。 */
    private Map<String, Object> submitAndWithdraw(long initiatorId, String title) throws Exception {
        Map<String, Object> submitted = submitLeave(initiatorId, title, 2, null);
        String instanceId = String.valueOf(submitted.get("instanceId"));
        Map<String, Object> withdrawn = postEmpty("/api/v1/instances/" + instanceId + "/withdraw", initiatorId);
        assertEquals(0, code(withdrawn), "撤回应成功：" + withdrawn);
        return submitted;
    }

    private Map<String, Object> messages(long userId, Map<String, String> query) throws Exception {
        MockHttpServletRequestBuilder builder = get("/api/v1/messages").header("Authorization", token(userId));
        for (Map.Entry<String, String> entry : query.entrySet()) {
            builder.param(entry.getKey(), entry.getValue());
        }
        Map<String, Object> resp = body(mockMvc.perform(builder).andReturn());
        assertEquals(0, code(resp), "消息列表应成功：" + resp);
        return data(resp);
    }

    private long unread(long userId) throws Exception {
        Map<String, Object> resp = body(mockMvc.perform(get("/api/v1/messages/count")
                .header("Authorization", token(userId))).andReturn());
        assertEquals(0, code(resp), "未读数查询应成功：" + resp);
        return ((Number) data(resp).get("unreadCount")).longValue();
    }

    private Map<String, Object> onlyTodo(long userId, String keyword) throws Exception {
        Map<String, Object> resp = body(mockMvc.perform(get("/api/v1/tasks/todo")
                .param("keyword", keyword)
                .header("Authorization", token(userId))).andReturn());
        assertEquals(0, code(resp), "待办查询应成功：" + resp);
        Map<String, Object> page = data(resp);
        assertEquals(1L, total(page), "该用户该单应恰好 1 条待办：" + page);
        return list(page).get(0);
    }

    private Map<String, Object> postJson(String path, long userId, Object req) throws Exception {
        return body(mockMvc.perform(post(path)
                .header("Authorization", token(userId))
                .contentType(MediaType.APPLICATION_JSON)
                .content(JsonUtils.toJson(req))).andReturn());
    }

    private Map<String, Object> postEmpty(String path, long userId) throws Exception {
        return body(mockMvc.perform(post(path)
                .header("Authorization", token(userId))).andReturn());
    }

    private Map<String, Object> deleteJson(String path, long userId) throws Exception {
        return body(mockMvc.perform(delete(path)
                .header("Authorization", token(userId))).andReturn());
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

    private long total(Map<String, Object> page) {
        return ((Number) page.get("total")).longValue();
    }

    private Map<String, String> params(String... keyValues) {
        Map<String, String> map = new LinkedHashMap<String, String>();
        for (int i = 0; i + 1 < keyValues.length; i += 2) {
            map.put(keyValues[i], keyValues[i + 1]);
        }
        return map;
    }

    private Map<String, Object> single(String key, Object value) {
        Map<String, Object> map = new LinkedHashMap<String, Object>();
        map.put(key, value);
        return map;
    }

    private List<String> single(String id) {
        List<String> ids = new ArrayList<String>();
        ids.add(id);
        return ids;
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
}
