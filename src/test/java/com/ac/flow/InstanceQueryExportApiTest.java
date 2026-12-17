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

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/**
 * 全量审批查询与导出契约测试（P1 FR-RPT-02，管理员/审计视角，叠加数据权限）。
 *
 * <p>场景：真实 Spring 上下文 + 真实 H2 + 真实鉴权拦截器。</p>
 * 1) 造数：王芳（技术部）审批中、李娜（人事部）审批中、王芳 3 天请假（主管与人事已同意 → 已通过）；
 * 2) 全量查询：admin 看到全部；keyword 匹配 title / instanceNo；flowCode / status / deptId 精确；按 start_time desc, id desc；
 * 3) 时间范围：仅日期时 end 取当日 23:59:59；非法时间 / status / deptId 40001；
 * 4) 数据权限：scope=3（本部门及以下）用户只看本部门实例 + 本人发起的，admin 不受限；无 system:user:list 权限 40300；
 *    导出同样叠加数据权限；
 * 5) 导出：text/csv; charset=UTF-8 + BOM + Content-Disposition attachment; filename="instances.csv"；
 *    列顺序与中文状态正确；行数与查询 total 一致；忽略分页；
 * 6) CSV 转义：标题含逗号 / 双引号 / 换行时整体加引号，内部双引号翻倍。
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:ac_instance_query_test;MODE=MySQL;DATABASE_TO_UPPER=FALSE;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver"
})
@AutoConfigureMockMvc
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class InstanceQueryExportApiTest {

    private static final long ADMIN = 1001L;
    private static final long ZHANG_LEI = 1002L;
    private static final long LI_NA = 1003L;
    private static final long WANG_FANG = 1004L;

    private static String wangFangPendingTitle;
    private static String wangFangPendingInstanceNo;
    private static String liNaPendingTitle;
    private static String wangFangPassedTitle;
    private static String escapedTitle;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private TokenService tokenService;

    /** 1) admin 全量查询 + 各筛选条件 + 字段与排序。 */
    @Test
    @Order(1)
    void adminQueriesAllInstancesWithFilters() throws Exception {
        prepareFixtures();

        Map<String, Object> resp = call(get("/api/v1/instances").param("pageSize", "100"), null, ADMIN);
        assertEquals(0, code(resp), "admin 全量查询应成功：" + resp);
        Map<String, Object> page = data(resp);
        assertTrue(((Number) page.get("total")).longValue() >= 3L, "应至少 3 笔：" + page);
        assertEquals(100L, ((Number) page.get("pageSize")).longValue());
        assertEquals(1L, ((Number) page.get("pageNum")).longValue());
        List<Map<String, Object>> rows = list(page.get("list"));
        assertTrue(rows.size() >= 3, "列表应返回全部实例");

        Map<String, Object> wangPending = find(rows, "title", wangFangPendingTitle);
        assertNotNull(wangPending, "admin 应看到王芳审批中的实例：" + titles(rows));
        assertTrue(wangPending.get("id") instanceof String, "id 必须为字符串：" + wangPending);
        assertTrue(wangPending.get("initiatorId") instanceof String, "initiatorId 必须为字符串：" + wangPending);
        assertTrue(wangPending.get("deptId") instanceof String, "deptId 必须为字符串：" + wangPending);
        assertEquals("1004", wangPending.get("initiatorId"));
        assertEquals("王芳", wangPending.get("initiatorName"));
        assertEquals("2", wangPending.get("deptId"));
        assertEquals("技术部", wangPending.get("deptName"));
        assertEquals("leave_flow", wangPending.get("flowCode"));
        assertEquals("请假审批", wangPending.get("flowName"));
        assertEquals(1, ((Number) wangPending.get("status")).intValue());
        assertEquals(wangFangPendingInstanceNo, wangPending.get("instanceNo"));
        assertNotNull(wangPending.get("currentNodeCode"));
        assertNotNull(wangPending.get("currentNodeName"));
        assertNotNull(wangPending.get("startTime"));
        assertNull(wangPending.get("endTime"), "审批中实例 endTime 应为 null");
        assertEquals(15, wangPending.size(), "列表项字段应与契约一致：" + wangPending.keySet());

        // 排序：start_time desc, id desc
        for (int i = 1; i < rows.size(); i++) {
            String prevTime = String.valueOf(rows.get(i - 1).get("startTime"));
            String curTime = String.valueOf(rows.get(i).get("startTime"));
            int cmp = curTime.compareTo(prevTime);
            assertTrue(cmp <= 0, "必须按 start_time desc 排序：" + prevTime + " -> " + curTime);
            if (cmp == 0) {
                long prevId = Long.parseLong(String.valueOf(rows.get(i - 1).get("id")));
                long curId = Long.parseLong(String.valueOf(rows.get(i).get("id")));
                assertTrue(curId < prevId, "start_time 相同时按 id desc 排序");
            }
        }

        // keyword 匹配 title
        Map<String, Object> byTitle = data(call(get("/api/v1/instances").param("keyword", wangFangPendingTitle), null, ADMIN));
        assertEquals(1L, ((Number) byTitle.get("total")).longValue(), "keyword 应匹配 title：" + byTitle);
        assertEquals(wangFangPendingTitle, list(byTitle.get("list")).get(0).get("title"));
        // keyword 匹配 instance_no
        Map<String, Object> byNo = data(call(get("/api/v1/instances").param("keyword", wangFangPendingInstanceNo), null, ADMIN));
        assertEquals(1L, ((Number) byNo.get("total")).longValue(), "keyword 应匹配 instance_no：" + byNo);
        assertEquals(wangFangPendingTitle, list(byNo.get("list")).get(0).get("title"));
        // flowCode 精确
        assertEquals(0L, ((Number) data(call(get("/api/v1/instances").param("flowCode", "no_such_flow"), null, ADMIN))
                .get("total")).longValue(), "flowCode 精确匹配，不存在的流程应为 0");
        Map<String, Object> byFlow = data(call(get("/api/v1/instances").param("flowCode", "leave_flow").param("pageSize", "100"), null, ADMIN));
        assertEquals(((Number) page.get("total")).longValue(), ((Number) byFlow.get("total")).longValue(),
                "演示数据全部是 leave_flow");
        // status 精确
        Map<String, Object> pending = data(call(get("/api/v1/instances").param("status", "1").param("pageSize", "100"), null, ADMIN));
        assertNotNull(find(list(pending.get("list")), "title", wangFangPendingTitle), "status=1 应包含审批中实例");
        assertNotNull(find(list(pending.get("list")), "title", liNaPendingTitle), "status=1 应包含人事部审批中实例");
        assertNull(find(list(pending.get("list")), "title", wangFangPassedTitle), "status=1 不应包含已通过实例");
        Map<String, Object> passed = data(call(get("/api/v1/instances").param("status", "2").param("pageSize", "100"), null, ADMIN));
        assertNotNull(find(list(passed.get("list")), "title", wangFangPassedTitle), "status=2 应包含已通过实例");
        assertEquals(0L, ((Number) data(call(get("/api/v1/instances").param("status", "3"), null, ADMIN)).get("total")).longValue(),
                "演示数据无已拒绝实例");
        // deptId 按发起部门
        Map<String, Object> hrDept = data(call(get("/api/v1/instances").param("deptId", "3").param("pageSize", "100"), null, ADMIN));
        assertTrue(((Number) hrDept.get("total")).longValue() >= 1L, "人事部至少 1 笔");
        for (Map<String, Object> row : list(hrDept.get("list"))) {
            assertEquals("3", row.get("deptId"), "deptId=3 只应返回人事部实例：" + row);
        }
        assertNotNull(find(list(hrDept.get("list")), "title", liNaPendingTitle));
        assertNull(find(list(hrDept.get("list")), "title", wangFangPendingTitle), "deptId=3 不应包含技术部实例");

        // 组合筛选
        Map<String, Object> combo = data(call(get("/api/v1/instances")
                .param("status", "1").param("deptId", "2").param("flowCode", "leave_flow")
                .param("keyword", wangFangPendingTitle), null, ADMIN));
        assertEquals(1L, ((Number) combo.get("total")).longValue(), "组合筛选应精确命中 1 条：" + combo);
        assertEquals(wangFangPendingTitle, list(combo.get("list")).get(0).get("title"));

        // 分页
        Map<String, Object> pageOne = data(call(get("/api/v1/instances").param("pageNum", "1").param("pageSize", "1"), null, ADMIN));
        assertEquals(1, list(pageOne.get("list")).size(), "pageSize=1 只返回 1 条");
        assertEquals(1L, ((Number) pageOne.get("pageNum")).longValue());
        Map<String, Object> pageTwo = data(call(get("/api/v1/instances").param("pageNum", "2").param("pageSize", "1"), null, ADMIN));
        assertEquals(1, list(pageTwo.get("list")).size());
        assertFalse(String.valueOf(list(pageOne.get("list")).get(0).get("id"))
                        .equals(String.valueOf(list(pageTwo.get("list")).get(0).get("id"))),
                "第 2 页应与第 1 页不同");
    }

    /** 2) 时间范围筛选（仅日期 end 取当日 23:59:59）与非法参数 40001。 */
    @Test
    @Order(2)
    void timeRangeAndInvalidParams() throws Exception {
        String today = LocalDate.now().toString();
        Map<String, Object> todayResp = data(call(get("/api/v1/instances")
                .param("keyword", wangFangPendingTitle).param("startTime", today).param("endTime", today), null, ADMIN));
        assertEquals(1L, ((Number) todayResp.get("total")).longValue(),
                "startTime/endTime 仅日期应包含当日实例：" + todayResp);

        String yesterday = LocalDate.now().minusDays(1).toString();
        Map<String, Object> yesterdayResp = data(call(get("/api/v1/instances")
                .param("keyword", wangFangPendingTitle).param("startTime", yesterday).param("endTime", yesterday), null, ADMIN));
        assertEquals(0L, ((Number) yesterdayResp.get("total")).longValue(), "区间为昨天不应命中今日实例");

        Map<String, Object> exactResp = data(call(get("/api/v1/instances")
                .param("keyword", wangFangPendingTitle)
                .param("startTime", today + " 00:00:00").param("endTime", today + " 23:59:59"), null, ADMIN));
        assertEquals(1L, ((Number) exactResp.get("total")).longValue(), "yyyy-MM-dd HH:mm:ss 区间应命中今日实例");

        Map<String, Object> beforeResp = data(call(get("/api/v1/instances")
                .param("keyword", wangFangPendingTitle).param("endTime", "2000-01-01"), null, ADMIN));
        assertEquals(0L, ((Number) beforeResp.get("total")).longValue(), "endTime 早于发起时间不应命中");
        Map<String, Object> afterResp = data(call(get("/api/v1/instances")
                .param("keyword", wangFangPendingTitle).param("startTime", "2999-01-01"), null, ADMIN));
        assertEquals(0L, ((Number) afterResp.get("total")).longValue(), "startTime 晚于发起时间不应命中");

        assertEquals(40001, code(call(get("/api/v1/instances").param("startTime", "2026-13-45"), null, ADMIN)),
                "非法 startTime 必须 40001");
        assertEquals(40001, code(call(get("/api/v1/instances").param("endTime", "not-a-date"), null, ADMIN)),
                "非法 endTime 必须 40001");
        assertEquals(40001, code(call(get("/api/v1/instances").param("status", "abc"), null, ADMIN)),
                "非法 status 必须 40001");
        assertEquals(40001, code(call(get("/api/v1/instances").param("deptId", "abc"), null, ADMIN)),
                "非法 deptId 必须 40001");
    }

    /** 3) 数据权限：非 ALL 只返回 dept ∈ 数据范围 或 发起人=本人；admin 不受限；无权限接口 40300。 */
    @Test
    @Order(3)
    void dataScopeAppliesToQueryAndExport() throws Exception {
        // 普通员工无 system:user:list → 40300
        assertEquals(40300, code(call(get("/api/v1/instances"), null, WANG_FANG)),
                "普通员工无 system:user:list，全量查询必须 40300");
        assertEquals(40300, code(call(get("/api/v1/instances/export"), null, WANG_FANG)),
                "普通员工无 system:user:list，导出必须 40300");
        // 未登录 → 40100
        MvcResult anon = mockMvc.perform(get("/api/v1/instances")).andReturn();
        assertEquals(40100, code(JsonUtils.parseMap(anon.getResponse().getContentAsString())), "未登录应 40100");

        // 给张雷（技术部，data_scope=4 的 EMPLOYEE）追加一个 data_scope=3 且带 system:user:list 的角色
        String roleId = createRole("IQ_SCOPE3", 3, Arrays.asList("6"));
        assignRoles(ZHANG_LEI, "3", roleId);
        try {
            Map<String, Object> resp = call(get("/api/v1/instances").param("pageSize", "100"), null, ZHANG_LEI);
            assertEquals(0, code(resp), "scope=3 用户带 system:user:list 应可查询：" + resp);
            Map<String, Object> page = data(resp);
            List<Map<String, Object>> rows = list(page.get("list"));
            assertTrue(rows.size() >= 1, "应能看到本部门实例：" + rows);
            for (Map<String, Object> row : rows) {
                boolean inScope = "2".equals(String.valueOf(row.get("deptId")))
                        || "1002".equals(String.valueOf(row.get("initiatorId")));
                assertTrue(inScope, "scope=3（技术部及以下）只应看到技术部或本人发起的实例：" + row);
            }
            assertNotNull(find(rows, "title", wangFangPendingTitle), "scope=3 应看到技术部王芳的实例");
            assertNotNull(find(rows, "title", wangFangPassedTitle), "scope=3 应看到技术部王芳已通过的实例");
            assertNull(find(rows, "title", liNaPendingTitle), "scope=3 不应看到人事部实例");
            long scopedTotal = ((Number) page.get("total")).longValue();

            // admin（*）不受限：仍能看到人事部实例
            Map<String, Object> adminResp = data(call(get("/api/v1/instances")
                    .param("keyword", liNaPendingTitle), null, ADMIN));
            assertEquals(1L, ((Number) adminResp.get("total")).longValue(), "admin 应看到人事部实例（不受限）");

            // 数据权限 + 筛选叠加
            Map<String, Object> filtered = data(call(get("/api/v1/instances")
                    .param("keyword", liNaPendingTitle), null, ZHANG_LEI));
            assertEquals(0L, ((Number) filtered.get("total")).longValue(), "范围外关键字应返回 0：" + filtered);

            // 导出同样叠加数据权限：导出全量行数 = 范围 total，且不含人事部实例
            ExportResult scopedExport = export(get("/api/v1/instances/export").param("pageSize", "1"), ZHANG_LEI);
            assertEquals(200, scopedExport.status);
            List<String> scopedLines = csvLines(scopedExport.body);
            assertEquals((int) scopedTotal + 1, scopedLines.size(),
                    "导出（忽略分页）行数应为数据范围内全部实例 + 表头：" + scopedLines);
            String scopedBody = new String(scopedExport.bytes, StandardCharsets.UTF_8);
            assertFalse(scopedBody.contains(liNaPendingTitle), "导出不得包含数据范围外的人事部实例");
            assertTrue(scopedBody.contains(wangFangPendingTitle), "导出应包含范围内实例");

            // 范围外条件导出：只有表头
            ExportResult emptyExport = export(get("/api/v1/instances/export").param("keyword", liNaPendingTitle), ZHANG_LEI);
            assertEquals(1, csvLines(emptyExport.body).size(), "范围外条件导出应只有表头");
        } finally {
            assignRoles(ZHANG_LEI, "3");
        }
    }

    /** 4) 导出：响应头、BOM、列顺序、中文状态、行数与查询一致、忽略分页。 */
    @Test
    @Order(4)
    void exportCsvHasBomHeadersAndRows() throws Exception {
        Map<String, Object> query = data(call(get("/api/v1/instances").param("status", "1").param("pageSize", "1"), null, ADMIN));
        long expectedTotal = ((Number) query.get("total")).longValue();
        assertTrue(expectedTotal >= 2L, "审批中实例应至少 2 笔");

        ExportResult result = export(get("/api/v1/instances/export").param("status", "1"), ADMIN);
        assertEquals(200, result.status, "导出 HTTP 状态应为 200");
        String contentType = String.valueOf(result.contentType).toLowerCase();
        assertTrue(contentType.startsWith("text/csv"), "Content-Type 应为 text/csv：" + result.contentType);
        assertTrue(contentType.contains("charset=utf-8"), "Content-Type 应带 charset=UTF-8：" + result.contentType);
        assertEquals("attachment; filename=\"instances.csv\"", result.contentDisposition,
                "Content-Disposition 应为 attachment; filename=\"instances.csv\"");

        // BOM：EF BB BF
        assertTrue(result.bytes.length > 3, "导出内容不应为空");
        assertEquals((byte) 0xEF, result.bytes[0], "CSV 必须以 UTF-8 BOM 开头");
        assertEquals((byte) 0xBB, result.bytes[1]);
        assertEquals((byte) 0xBF, result.bytes[2]);
        String body = new String(result.bytes, StandardCharsets.UTF_8);
        assertTrue(body.startsWith("\uFEFF单号,标题,流程,发起人,部门,状态,当前节点,发起时间,结束时间,耗时秒\r\n"),
                "首行应为带 BOM 的表头且以 CRLF 结尾：" + body.substring(0, Math.min(80, body.length())));

        List<String> lines = csvLines(result.body);
        assertEquals((int) expectedTotal + 1, lines.size(),
                "导出（忽略分页）行数应等于 status=1 的 total + 表头：" + lines.size() + " vs " + expectedTotal);
        boolean foundWang = false;
        for (String line : lines.subList(1, lines.size())) {
            String[] cols = line.split(",", -1);
            assertEquals(10, cols.length, "每行应 10 列：" + line);
            if (line.contains(wangFangPendingTitle)) {
                foundWang = true;
                assertEquals(wangFangPendingInstanceNo, cols[0], "第 1 列应为单号");
                assertEquals(wangFangPendingTitle, cols[1], "第 2 列应为标题");
                assertEquals("请假审批", cols[2], "第 3 列应为流程名");
                assertEquals("王芳", cols[3], "第 4 列应为发起人");
                assertEquals("技术部", cols[4], "第 5 列应为部门");
                assertEquals("审批中", cols[5], "第 6 列状态应为中文：审批中");
                assertEquals("直属主管审批", cols[6], "第 7 列应为当前节点");
                assertFalse(cols[7].isEmpty(), "第 8 列发起时间不应为空");
                assertEquals("", cols[8], "审批中实例结束时间应为空");
                assertEquals("", cols[9], "审批中实例耗时秒应为空");
            }
        }
        assertTrue(foundWang, "导出应包含王芳审批中的实例：" + lines);

        // 已通过实例：状态中文「已通过」，结束时间与耗时非空
        ExportResult passedExport = export(get("/api/v1/instances/export").param("status", "2"), ADMIN);
        String passedBody = new String(passedExport.bytes, StandardCharsets.UTF_8);
        assertTrue(passedBody.contains("已通过"), "status=2 导出状态应为「已通过」");
        boolean foundPassed = false;
        for (String line : csvLines(passedExport.body).subList(1, csvLines(passedExport.body).size())) {
            String[] cols = line.split(",", -1);
            if (line.contains(wangFangPassedTitle)) {
                foundPassed = true;
                assertEquals("已通过", cols[5]);
                assertFalse(cols[7].isEmpty(), "已通过实例发起时间不应为空");
                assertFalse(cols[8].isEmpty(), "已通过实例结束时间不应为空");
                assertFalse(cols[9].isEmpty(), "已通过实例耗时秒不应为空");
            }
        }
        assertTrue(foundPassed, "导出应包含已通过实例");

        // 忽略分页：pageNum=99&pageSize=1 仍导出全部
        ExportResult ignoredPaging = export(get("/api/v1/instances/export")
                .param("status", "1").param("pageNum", "99").param("pageSize", "1"), ADMIN);
        assertEquals(lines.size(), csvLines(ignoredPaging.body).size(), "导出应忽略分页参数");
        // 单条件导出：deptId=3 只含人事部
        ExportResult hrExport = export(get("/api/v1/instances/export").param("deptId", "3"), ADMIN);
        String hrBody = new String(hrExport.bytes, StandardCharsets.UTF_8);
        assertTrue(hrBody.contains(liNaPendingTitle), "deptId=3 导出应包含人事部实例");
        assertFalse(hrBody.contains(wangFangPendingTitle), "deptId=3 导出不应包含技术部实例");
    }

    /** 5) CSV 转义：逗号 / 双引号 / 换行整体加引号，内部双引号翻倍。 */
    @Test
    @Order(5)
    void exportEscapesCsvSpecialCharacters() throws Exception {
        escapedTitle = "导出转义,含\"引号\"\n第二行-" + System.nanoTime();
        Map<String, Object> submit = new LinkedHashMap<String, Object>();
        submit.put("flowCode", "leave_flow");
        submit.put("title", escapedTitle);
        submit.put("formData", formData(2));
        assertEquals(0, code(call(post("/api/v1/instances"), submit, WANG_FANG)), "含特殊字符标题的提交应成功");

        ExportResult result = export(get("/api/v1/instances/export").param("keyword", "导出转义"), ADMIN);
        String body = new String(result.bytes, StandardCharsets.UTF_8);
        String expectedField = "\"导出转义,含\"\"引号\"\"\n第二行-" + System.nanoTime();
        // 直接用真实标题构造期望字段
        expectedField = "\"" + escapedTitle.replace("\"", "\"\"") + "\"";
        assertTrue(body.contains(expectedField),
                "含逗号/引号/换行的标题必须整体加引号且内部引号翻倍，期望包含：" + expectedField);
        assertTrue(body.contains("\r\n") || body.contains("\n"), "CSV 行以 CRLF 结尾");
        // 转义后仍只有 1 条数据行（换行被包在引号内，不破坏记录数）
        String[] lines = body.split("\r\n");
        assertEquals(2, lines.length, "转义后应为 表头 + 1 条数据：" + Arrays.toString(lines));
    }

    // ==================== 造数 ====================

    /** 王芳（技术部）审批中、李娜（人事部）审批中、王芳 3 天请假已通过（主管 + 人事同意）。 */
    private void prepareFixtures() throws Exception {
        if (wangFangPendingTitle != null) {
            return;
        }
        wangFangPendingTitle = "全量查询-王芳审批中-" + System.nanoTime();
        wangFangPendingInstanceNo = submit(WANG_FANG, wangFangPendingTitle, 2);
        liNaPendingTitle = "全量查询-李娜审批中-" + System.nanoTime();
        submit(LI_NA, liNaPendingTitle, 2);
        wangFangPassedTitle = "全量查询-王芳已通过-" + System.nanoTime();
        submit(WANG_FANG, wangFangPassedTitle, 3);
        // 3 天：直属主管张雷同意 → 人事审批（李娜）同意 → 已通过
        String taskId = String.valueOf(onlyTodo(ZHANG_LEI, wangFangPassedTitle).get("taskId"));
        assertEquals(0, code(call(post("/api/v1/tasks/" + taskId + "/approve"), opinion("同意"), ZHANG_LEI)),
                "主管同意应成功");
        String hrTaskId = String.valueOf(onlyTodo(LI_NA, wangFangPassedTitle).get("taskId"));
        Map<String, Object> approved = call(post("/api/v1/tasks/" + hrTaskId + "/approve"), opinion("同意"), LI_NA);
        assertEquals(0, code(approved), "人事同意应成功：" + approved);
        assertEquals(2, ((Number) data(approved).get("instanceStatus")).intValue(), "两人同意后实例应为已通过");
    }

    private Map<String, Object> opinion(String text) {
        Map<String, Object> body = new LinkedHashMap<String, Object>();
        body.put("opinion", text);
        return body;
    }

    private String submit(long initiatorId, String title, int days) throws Exception {
        Map<String, Object> req = new LinkedHashMap<String, Object>();
        req.put("flowCode", "leave_flow");
        req.put("title", title);
        req.put("formData", formData(days));
        Map<String, Object> resp = call(post("/api/v1/instances"), req, initiatorId);
        assertEquals(0, code(resp), "发起应成功：" + resp);
        return String.valueOf(data(resp).get("instanceNo"));
    }

    private Map<String, Object> formData(int days) {
        Map<String, Object> formData = new LinkedHashMap<String, Object>();
        formData.put("leaveType", "annual");
        formData.put("startDate", "2026-12-15");
        formData.put("endDate", "2026-12-16");
        formData.put("days", Integer.valueOf(days));
        formData.put("reason", "全量查询契约用例");
        return formData;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> onlyTodo(long userId, String keyword) throws Exception {
        Map<String, Object> resp = call(get("/api/v1/tasks/todo").param("keyword", keyword), null, userId);
        assertEquals(0, code(resp), "待办查询应成功：" + resp);
        Map<String, Object> page = data(resp);
        assertEquals(1L, ((Number) page.get("total")).longValue(), "应恰好 1 条待办：" + page);
        return ((List<Map<String, Object>>) page.get("list")).get(0);
    }

    private String createRole(String roleCode, int dataScope, List<String> menuIds) throws Exception {
        Map<String, Object> body = new LinkedHashMap<String, Object>();
        body.put("roleCode", roleCode);
        body.put("roleName", roleCode + "名称");
        body.put("dataScope", Integer.valueOf(dataScope));
        body.put("menuIds", menuIds);
        Map<String, Object> resp = call(post("/api/v1/roles"), body, ADMIN);
        assertEquals(0, code(resp), "创建角色应成功：" + resp);
        return String.valueOf(data(resp).get("id"));
    }

    private void assignRoles(long userId, String... roleIds) throws Exception {
        Map<String, Object> body = new LinkedHashMap<String, Object>();
        body.put("roleIds", new ArrayList<String>(Arrays.asList(roleIds)));
        Map<String, Object> resp = call(put("/api/v1/users/" + userId), body, ADMIN);
        assertEquals(0, code(resp), "重新分配角色应成功：" + resp);
    }

    // ==================== HTTP / CSV 辅助 ====================

    private static final class ExportResult {
        int status;
        String contentType;
        String contentDisposition;
        byte[] bytes;
        String body;
    }

    private ExportResult export(MockHttpServletRequestBuilder builder, long userId) throws Exception {
        builder.header("Authorization", token(userId));
        MvcResult result = mockMvc.perform(builder).andReturn();
        ExportResult export = new ExportResult();
        export.status = result.getResponse().getStatus();
        export.contentType = result.getResponse().getContentType();
        export.contentDisposition = result.getResponse().getHeader("Content-Disposition");
        export.bytes = result.getResponse().getContentAsByteArray();
        export.body = new String(export.bytes, StandardCharsets.UTF_8);
        return export;
    }

    /** 按 CSV 记录切分（CRLF 结尾）；忽略末尾空串。 */
    private List<String> csvLines(String body) {
        List<String> lines = new ArrayList<String>();
        for (String line : body.split("\r\n")) {
            if (!line.isEmpty()) {
                lines.add(line);
            }
        }
        return lines;
    }

    private Map<String, Object> call(MockHttpServletRequestBuilder builder, Map<String, Object> body, long userId)
            throws Exception {
        builder.header("Authorization", token(userId));
        if (body != null) {
            builder.contentType(MediaType.APPLICATION_JSON).content(JsonUtils.toJson(body));
        }
        MvcResult result = mockMvc.perform(builder).andReturn();
        assertEquals(200, result.getResponse().getStatus(),
                "统一 HTTP 200 + body.code：" + result.getResponse().getContentAsString());
        return JsonUtils.parseMap(result.getResponse().getContentAsString());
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

    private int code(Map<String, Object> resp) {
        return ((Number) resp.get("code")).intValue();
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> data(Map<String, Object> resp) {
        Object value = resp.get("data");
        return value instanceof Map ? (Map<String, Object>) value : new LinkedHashMap<String, Object>();
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> list(Object value) {
        return value instanceof List ? (List<Map<String, Object>>) value : new ArrayList<Map<String, Object>>();
    }

    private Map<String, Object> find(List<Map<String, Object>> rows, String key, String value) {
        for (Map<String, Object> row : rows) {
            if (value.equals(String.valueOf(row.get(key)))) {
                return row;
            }
        }
        return null;
    }

    private String titles(List<Map<String, Object>> rows) {
        List<String> titles = new ArrayList<String>();
        for (Map<String, Object> row : rows) {
            titles.add(String.valueOf(row.get("title")));
        }
        return titles.toString();
    }
}
