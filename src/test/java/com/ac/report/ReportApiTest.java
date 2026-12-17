package com.ac.report;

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

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * 统计报表接口契约测试（需求 4.9.3，6 个 GET 接口）。
 *
 * <p>场景：真实 Spring 上下文 + 真实 H2 + 真实鉴权拦截器，全部走 HTTP 契约。</p>
 * 1) 造 2 笔实例：一笔（zhang.lei，技术部）由 admin 审批通过 → 已通过；
 *    一笔（li.na，人事部）停留审批中（同时覆盖两个部门，用于部门对比断言）；
 * 2) 概览：todayStart ≥ 2、todoCount ≥ 1、doneToday ≥ 1，passRate 落在 0 ~ 1，
 *    avgDurationSeconds / timeoutCount 非 null 且非负；
 * 3) 趋势：显式查今天，返回 1 个点且 date = 今天、startCount ≥ 2、finishCount ≥ 1、avgDurationSeconds 非 null；
 *    缺省参数返回最近 14 天；
 * 4) 模板排行含本次流程 leave_flow（流程名请假审批），发起量 ≥ 2；
 * 5) 部门对比返回部门名（一次查询取回），deptId 以字符串输出不丢精度；
 * 6) 个人工作量：普通员工 wang.fang 40300，admin 200 且有数据；
 * 7) 日期非法（2026-13-45）与 startDate 大于 endDate 均返回 40001。
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:ac_report_test;MODE=MySQL;DATABASE_TO_UPPER=FALSE;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver"
})
@AutoConfigureMockMvc
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class ReportApiTest {

    private static final long ADMIN = 1001L;
    private static final long ZHANG_LEI = 1002L;
    private static final long LI_NA = 1003L;
    private static final long WANG_FANG = 1004L;

    private static String passedTitle;

    private static String pendingTitle;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private TokenService tokenService;

    /** 造数 + 概览：1 笔通过、1 笔审批中，概览的今日指标必须反映这两笔。 */
    @Test
    @Order(1)
    void overviewReflectsTodayActivity() throws Exception {
        passedTitle = "报表概览-已通过-" + System.nanoTime();
        pendingTitle = "报表概览-审批中-" + System.nanoTime();
        String passedInstanceId = submit(ZHANG_LEI, passedTitle);
        submit(LI_NA, pendingTitle);

        String taskId = String.valueOf(onlyTodo(ADMIN, passedTitle).get("taskId"));
        Map<String, Object> approved = postAction(ADMIN, taskId, "approve", "{\"opinion\":\"同意\"}");
        assertEquals(0, code(approved), "admin 审批通过应成功：" + approved);
        Map<String, Object> detail = detail(ZHANG_LEI, passedInstanceId);
        assertEquals(2, ((Number) instanceOf(detail).get("status")).intValue(),
                "审批通过后实例应为已通过（status=2）");

        Map<String, Object> resp = getJson("/api/v1/reports/overview", ADMIN);
        assertEquals(0, code(resp), "概览应成功：" + resp);
        Map<String, Object> overview = data(resp);
        assertTrue(((Number) overview.get("todayStart")).longValue() >= 2L,
                "今日发起应至少包含本次 2 笔：" + overview);
        assertTrue(((Number) overview.get("todoCount")).longValue() >= 1L,
                "当前待办应至少包含审批中的那 1 笔：" + overview);
        assertTrue(((Number) overview.get("doneToday")).longValue() >= 1L,
                "今日已办应至少包含 admin 刚处理的 1 条：" + overview);

        double passRate = ((Number) overview.get("passRate")).doubleValue();
        assertTrue(passRate >= 0.0D && passRate <= 1.0D, "近 30 天通过率必须落在 0~1：" + overview);
        assertTrue(((Number) overview.get("avgDurationSeconds")).longValue() >= 0L,
                "平均处理时长不得为负：" + overview);
        assertTrue(((Number) overview.get("timeoutCount")).longValue() >= 0L,
                "超时任务数不得为负：" + overview);
    }

    /** 趋势：显式区间按日返回，数值非空；缺省区间为最近 14 天。 */
    @Test
    @Order(2)
    void trendReturnsDailyPointsAndDefaultsTo14Days() throws Exception {
        String today = LocalDate.now().toString();
        Map<String, Object> resp = getJsonRange("/api/v1/reports/trend", ADMIN, today, today);
        assertEquals(0, code(resp), "趋势应成功：" + resp);
        List<Map<String, Object>> points = dataList(resp);
        assertEquals(1, points.size(), "单日区间应只有 1 个数据点：" + points);
        Map<String, Object> point = points.get(0);
        assertEquals(today, point.get("date"), "数据点日期必须等于查询日期");
        assertNotNull(point.get("startCount"), "startCount 不得为 null");
        assertNotNull(point.get("finishCount"), "finishCount 不得为 null");
        assertNotNull(point.get("avgDurationSeconds"), "avgDurationSeconds 不得为 null");
        assertTrue(((Number) point.get("startCount")).longValue() >= 2L, "当日发起量应至少 2：" + point);
        assertTrue(((Number) point.get("finishCount")).longValue() >= 1L, "当日完成量应至少 1：" + point);

        Map<String, Object> defaultResp = getJson("/api/v1/reports/trend", ADMIN);
        assertEquals(0, code(defaultResp), "趋势缺省区间应成功：" + defaultResp);
        assertEquals(14, dataList(defaultResp).size(), "趋势缺省应返回最近 14 天");
    }

    /** 模板排行：包含本次发起量最大的流程，按发起量倒序。 */
    @Test
    @Order(3)
    void byFlowContainsSubmittedFlow() throws Exception {
        Map<String, Object> resp = getJson("/api/v1/reports/by-flow", ADMIN);
        assertEquals(0, code(resp), "模板排行应成功：" + resp);
        List<Map<String, Object>> rows = dataList(resp);
        assertTrue(rows.size() <= 20, "模板排行最多 20 条：" + rows.size());
        Map<String, Object> leave = findRow(rows, "flowCode", "leave_flow");
        assertNotNull(leave, "模板排行必须包含 leave_flow：" + rows);
        assertEquals("请假审批", leave.get("flowName"), "流程名应与演示数据一致：" + leave);
        assertTrue(((Number) leave.get("startCount")).longValue() >= 2L, "leave_flow 发起量应至少 2：" + leave);
        assertNotNull(leave.get("passRate"));
        assertNotNull(leave.get("avgDurationSeconds"));
    }

    /** 部门对比：部门名一次取回（发起人分属技术部 / 人事部），deptId 以字符串输出。 */
    @Test
    @Order(4)
    void byDeptReturnsDeptNamesWithStringIds() throws Exception {
        Map<String, Object> resp = getJson("/api/v1/reports/by-dept", ADMIN);
        assertEquals(0, code(resp), "部门对比应成功：" + resp);
        List<Map<String, Object>> rows = dataList(resp);
        assertTrue(rows.size() >= 2, "至少应有 2 个部门（技术部 / 人事部）：" + rows);

        Map<String, Object> hrDept = findRow(rows, "deptId", "3");
        assertNotNull(hrDept, "应包含人事部（li.na 发起的实例）：" + rows);
        assertEquals("人事部", hrDept.get("deptName"), "部门名必须一次查询取回：" + hrDept);

        Map<String, Object> techDept = findRow(rows, "deptId", "2");
        assertNotNull(techDept, "应包含技术部：" + rows);
        assertEquals("技术部", techDept.get("deptName"), "部门名必须一次查询取回：" + techDept);
        assertTrue(techDept.get("deptId") instanceof String, "deptId 必须序列化为字符串：" + techDept);
        assertTrue(((Number) techDept.get("startCount")).longValue() >= 1L, "技术部发起量应至少 1：" + techDept);
        assertTrue(((Number) techDept.get("avgDurationSeconds")).longValue() >= 0L);
        assertNotNull(techDept.get("timeoutRate"));
        assertTrue(((Number) techDept.get("timeoutRate")).doubleValue() >= 0.0D);
    }

    /** 个人工作量：普通员工 40300，admin 200 且有数据（userId 为字符串）。 */
    @Test
    @Order(5)
    void byUserIsAdminOnly() throws Exception {
        Map<String, Object> forbidden = getJson("/api/v1/reports/by-user", WANG_FANG);
        assertEquals(40300, code(forbidden), "普通员工访问个人工作量必须 40300：" + forbidden);

        Map<String, Object> resp = getJson("/api/v1/reports/by-user", ADMIN);
        assertEquals(0, code(resp), "admin 访问个人工作量应成功：" + resp);
        List<Map<String, Object>> rows = dataList(resp);
        assertTrue(rows.size() >= 1, "admin 今日处理过任务，个人工作量不应为空：" + rows);
        Map<String, Object> adminRow = findRow(rows, "userId", "1001");
        assertNotNull(adminRow, "应包含 admin 的处理量：" + rows);
        assertEquals("系统管理员", adminRow.get("userName"));
        assertTrue(adminRow.get("userId") instanceof String, "userId 必须序列化为字符串：" + adminRow);
        assertTrue(((Number) adminRow.get("doneCount")).longValue() >= 1L, "admin 今日已办应至少 1：" + adminRow);
        assertTrue(((Number) adminRow.get("avgHandleSeconds")).longValue() >= 0L);
        assertTrue(((Number) adminRow.get("timeoutCount")).longValue() >= 0L);
    }

    /** 日期非法：格式错误与 startDate 大于 endDate 都必须 40001，且 msg 说明原因。 */
    @Test
    @Order(6)
    void invalidDateRangeReturns40001() throws Exception {
        Map<String, Object> badFormat = getJsonRange("/api/v1/reports/trend", ADMIN, "2026-13-45", "2026-12-15");
        assertEquals(40001, code(badFormat), "非法日期格式必须 40001：" + badFormat);
        assertTrue(String.valueOf(badFormat.get("msg")).contains("yyyy-MM-dd"), "msg 应说明合法格式：" + badFormat);

        Map<String, Object> reversed = getJsonRange("/api/v1/reports/by-flow", ADMIN, "2026-12-16", "2026-12-15");
        assertEquals(40001, code(reversed), "startDate 大于 endDate 必须 40001：" + reversed);
        assertTrue(String.valueOf(reversed.get("msg")).contains("startDate"), "msg 应说明区间非法：" + reversed);
    }

    private String submit(long initiatorId, String title) throws Exception {
        Map<String, Object> formData = new LinkedHashMap<String, Object>();
        formData.put("leaveType", "annual");
        formData.put("startDate", "2026-12-15");
        formData.put("endDate", "2026-12-16");
        formData.put("days", Integer.valueOf(2));
        formData.put("reason", "统计报表契约用例");
        Map<String, Object> req = new LinkedHashMap<String, Object>();
        req.put("flowCode", "leave_flow");
        req.put("title", title);
        req.put("formData", formData);
        Map<String, Object> resp = body(mockMvc.perform(post("/api/v1/instances")
                .header("Authorization", token(initiatorId))
                .contentType(MediaType.APPLICATION_JSON)
                .content(JsonUtils.toJson(req))).andReturn());
        assertEquals(0, code(resp), "发起应成功：" + resp);
        return String.valueOf(data(resp).get("instanceId"));
    }

    private Map<String, Object> onlyTodo(long userId, String keyword) throws Exception {
        Map<String, Object> resp = body(mockMvc.perform(get("/api/v1/tasks/todo")
                .param("keyword", keyword)
                .header("Authorization", token(userId))).andReturn());
        assertEquals(0, code(resp), "待办查询应成功：" + resp);
        Map<String, Object> page = data(resp);
        assertEquals(1L, ((Number) page.get("total")).longValue(), "该流程应恰好 1 条待办：" + page);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> rows = (List<Map<String, Object>>) page.get("list");
        return rows.get(0);
    }

    private Map<String, Object> postAction(long userId, String taskId, String action, String json) throws Exception {
        return body(mockMvc.perform(post("/api/v1/tasks/" + taskId + "/" + action)
                .header("Authorization", token(userId))
                .contentType(MediaType.APPLICATION_JSON)
                .content(json)).andReturn());
    }

    private Map<String, Object> detail(long userId, String instanceId) throws Exception {
        Map<String, Object> resp = body(mockMvc.perform(get("/api/v1/instances/" + instanceId)
                .header("Authorization", token(userId))).andReturn());
        assertEquals(0, code(resp), "实例详情应成功：" + resp);
        return data(resp);
    }

    private Map<String, Object> getJson(String path, long userId) throws Exception {
        return body(mockMvc.perform(get(path).header("Authorization", token(userId))).andReturn());
    }

    private Map<String, Object> getJsonRange(String path, long userId, String startDate, String endDate)
            throws Exception {
        MockHttpServletRequestBuilder builder = get(path).header("Authorization", token(userId));
        if (startDate != null) {
            builder = builder.param("startDate", startDate);
        }
        if (endDate != null) {
            builder = builder.param("endDate", endDate);
        }
        return body(mockMvc.perform(builder).andReturn());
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
    private List<Map<String, Object>> dataList(Map<String, Object> resp) {
        return (List<Map<String, Object>>) resp.get("data");
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> instanceOf(Map<String, Object> detail) {
        return (Map<String, Object>) detail.get("instance");
    }

    private Map<String, Object> findRow(List<Map<String, Object>> rows, String field, String expected) {
        for (Map<String, Object> row : rows) {
            if (expected.equals(String.valueOf(row.get(field)))) {
                return row;
            }
        }
        return null;
    }
}
