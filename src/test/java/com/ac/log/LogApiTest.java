package com.ac.log;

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
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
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

/**
 * 日志（FR-SYS-05）契约测试：真实 Spring 上下文 + 真实 H2 内存库 + 真实鉴权/操作日志拦截器（全部走 HTTP）。
 *
 * <p>覆盖：</p>
 * 1) 登录日志：登录成功 / 口令错误 / 账号不存在 / 参数为空都写 sys_log_login；result 1/0、message 为失败原因、
 *    IP 取 X-Forwarded-For 第一个地址、User-Agent 截断保存、时间格式 yyyy-MM-dd HH:mm:ss、按时间倒序；日志不含口令明文；
 * 2) 操作日志：写接口（POST /roles、POST /auth/change-password、POST /auth/login）后 sys_log_oper 有记录，
 *    模块/操作/方法/URI/状态/耗时/操作人/IP/traceId 齐全；oldPassword/newPassword/password 在 requestParams 中脱敏为 ******，
 *    result_code 落库，全表无口令明文；
 * 3) 查询：登录日志 username 模糊 + 分页 + 时间范围（仅日期按天补齐、完整时间精确到秒）、非法时间 40001；
 *    操作日志 operator 模糊 / module 模糊 / keyword 匹配 uri 或 requestParams + 分页 + 时间范围；
 *    未登录 40100，无 system:user:list 权限 40300；
 * 4) 导出：text/csv; charset=UTF-8、带 UTF-8 BOM、Content-Disposition 给出文件名、忽略分页导出全部、
 *    CSV 逗号/引号/换行转义（JSON 请求参数在 CSV 中双引号翻倍并被包裹）。
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:ac_log_api_test;MODE=MySQL;DATABASE_TO_UPPER=FALSE;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "app.log.retention.enabled=false"
})
@AutoConfigureMockMvc
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class LogApiTest {

    private static final long ADMIN = 1001L;
    private static final long LI_NA = 1003L;
    private static final long WANG_FANG = 1004L;

    private static final String AGENT = "LogApiTest-Agent/1.0 (Windows, Test)";
    private static final String XFF = "203.0.113.9, 10.0.0.1";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private TokenService tokenService;

    @Autowired
    private DataSource dataSource;

    /** 登录成功 / 失败都写登录日志，字段、IP、UA、时间格式与排序正确，且不写口令。 */
    @Test
    @Order(1)
    void loginSuccessAndFailureBothWriteLoginLogWithoutPassword() throws Exception {
        String ghost = "ghost-" + System.nanoTime();

        Map<String, Object> ok = login("wang.fang", "Test@123", XFF, AGENT);
        assertEquals(0, code(ok), "王芳登录应成功：" + ok);
        Map<String, Object> wrongPassword = login("wang.fang", "Wrong@999", XFF, AGENT);
        assertEquals(40101, code(wrongPassword), "口令错误应 40101：" + wrongPassword);
        Map<String, Object> noSuchUser = login(ghost, "Whatever@123", XFF, AGENT);
        assertEquals(40101, code(noSuchUser), "账号不存在应 40101：" + noSuchUser);
        Map<String, Object> blank = login("", "", XFF, AGENT);
        assertEquals(40001, code(blank), "账号与口令为空应 40001：" + blank);

        assertFalse(JsonUtils.toJson(wrongPassword).contains("Wrong@999"), "登录失败响应不得回显口令");
        assertEquals(0L, countSql("SELECT COUNT(*) FROM sys_log_login WHERE message LIKE '%Test@123%' "
                        + "OR message LIKE '%Wrong@999%' OR message LIKE '%Whatever@123%'"),
                "sys_log_login.message 绝不得写入口令明文");

        // 王芳：成功 1 条 + 口令错误 1 条，按 login_time desc, id desc（最新的失败在前）
        Map<String, Object> page = loginLogs(ADMIN, params("username", "wang.fang", "pageSize", "100"));
        assertEquals(2L, total(page), "王芳应恰有 2 条登录日志：" + page);
        List<Map<String, Object>> rows = list(page);
        assertEquals(2, rows.size());
        assertEquals(0, ((Number) rows.get(0).get("result")).intValue(), "最新一条应为失败登录");
        assertEquals(1, ((Number) rows.get(1).get("result")).intValue(), "较早一条应为成功登录");

        Map<String, Object> success = rows.get(1);
        assertEquals("wang.fang", success.get("username"));
        assertEquals("1004", String.valueOf(success.get("userId")), "userId 以字符串输出且为 1004");
        assertEquals("203.0.113.9", success.get("ip"), "IP 取 X-Forwarded-For 第一个地址");
        assertEquals(AGENT, success.get("userAgent"));
        assertEquals("登录成功", success.get("message"));
        assertNotNull(success.get("id"));
        assertTrue(String.valueOf(success.get("loginTime")).matches("\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}"),
                "loginTime 必须为 yyyy-MM-dd HH:mm:ss：" + success.get("loginTime"));

        Map<String, Object> failure = rows.get(0);
        assertEquals(0, ((Number) failure.get("result")).intValue());
        assertEquals("口令错误", failure.get("message"));
        assertEquals("1004", String.valueOf(failure.get("userId")), "口令错误时账号存在，userId 应为 1004");
        assertEquals("203.0.113.9", failure.get("ip"));
        assertEquals(AGENT, failure.get("userAgent"));

        // 账号不存在：userId 为 null，message=账号不存在
        Map<String, Object> ghostPage = loginLogs(ADMIN, params("username", ghost, "pageSize", "10"));
        assertEquals(1L, total(ghostPage), "不存在账号也应写 1 条登录日志：" + ghostPage);
        Map<String, Object> ghostRow = list(ghostPage).get(0);
        assertEquals(0, ((Number) ghostRow.get("result")).intValue());
        assertEquals("账号不存在", ghostRow.get("message"));
        assertNull(ghostRow.get("userId"), "账号不存在时 userId 必须为 null");
        assertEquals(AGENT, ghostRow.get("userAgent"));
    }

    /** 写接口产生操作日志，request_params 中 password 等敏感键已脱敏、无明文；result_code 落库。 */
    @Test
    @Order(2)
    void writeOperationsAreLoggedAndSensitiveParamsAreMasked() throws Exception {
        String roleCode = "LOG_ROLE_" + System.nanoTime();
        Map<String, Object> created = postJson("/api/v1/roles", ADMIN, role(roleCode));
        assertEquals(0, code(created), "新增角色应成功：" + created);

        Map<String, Object> operPage = operLogs(ADMIN, params("keyword", roleCode, "pageSize", "10"));
        assertEquals(1L, total(operPage), "新增角色应恰有 1 条操作日志：" + operPage);
        Map<String, Object> row = list(operPage).get(0);
        assertEquals("角色管理", row.get("module"), "roles 应映射为 角色管理");
        assertEquals("新增", row.get("action"), "POST 应映射为 新增");
        assertEquals("POST", row.get("method"));
        assertEquals("/api/v1/roles", row.get("uri"));
        assertEquals(200, ((Number) row.get("httpStatus")).intValue());
        assertEquals("1001", String.valueOf(row.get("operatorId")), "operatorId 以字符串输出且为 1001");
        assertEquals("系统管理员", row.get("operatorName"));
        assertNotNull(row.get("ip"));
        assertNotNull(row.get("traceId"));
        assertNotNull(row.get("createdTime"));
        assertTrue(((Number) row.get("costMs")).longValue() >= 0L, "costMs 应 >= 0");
        assertTrue(String.valueOf(row.get("requestParams")).contains(roleCode),
                "requestParams 应记录 JSON 请求体：" + row.get("requestParams"));

        // 改密：oldPassword / newPassword 均为敏感键 → ******，且日志中没有任何明文
        String oldPassword = "Test@123";
        String newPassword = "NewPass@456";
        Map<String, Object> changed = postJson("/api/v1/auth/change-password", LI_NA,
                mapOf("oldPassword", oldPassword, "newPassword", newPassword));
        assertEquals(0, code(changed), "李娜改密应成功：" + changed);

        Map<String, Object> changeLogs = operLogs(ADMIN, params("keyword", "change-password", "pageSize", "10"));
        assertEquals(1L, total(changeLogs), "改密应恰有 1 条操作日志：" + changeLogs);
        Map<String, Object> changeRow = list(changeLogs).get(0);
        String changeParams = String.valueOf(changeRow.get("requestParams"));
        assertEquals("认证", changeRow.get("module"));
        assertEquals("新增", changeRow.get("action"), "POST 改密按约定映射为 新增");
        assertEquals("/api/v1/auth/change-password", changeRow.get("uri"));
        assertEquals("李娜", changeRow.get("operatorName"));
        assertTrue(changeParams.contains("\"oldPassword\":\"******\""), "oldPassword 必须脱敏为 ******：" + changeParams);
        assertTrue(changeParams.contains("\"newPassword\":\"******\""), "newPassword 必须脱敏为 ******：" + changeParams);
        assertFalse(changeParams.contains(oldPassword), "requestParams 不得出现原口令明文：" + changeParams);
        assertFalse(changeParams.contains(newPassword), "requestParams 不得出现新口令明文：" + changeParams);
        assertFalse(String.valueOf(changeRow.get("uri")).contains(oldPassword), "uri 不得出现口令明文");

        // 登录请求体中的 password 同样脱敏（步骤 1 的 4 次登录都应有操作日志）
        Map<String, Object> loginLogs = operLogs(ADMIN, params("keyword", "/api/v1/auth/login", "pageSize", "10"));
        assertTrue(total(loginLogs) >= 4L, "步骤 1 的登录请求都应产生操作日志：" + loginLogs);
        for (Map<String, Object> item : list(loginLogs)) {
            String p = String.valueOf(item.get("requestParams"));
            assertTrue(p.contains("\"password\":\"******\""), "登录请求 password 必须脱敏：" + p);
            assertFalse(p.contains("Test@123") || p.contains("Wrong@999") || p.contains("Whatever@123"),
                    "登录操作日志不得含口令明文：" + p);
        }

        assertEquals(0L, countSql("SELECT COUNT(*) FROM sys_log_oper WHERE request_params LIKE '%Test@123%' "
                        + "OR request_params LIKE '%NewPass@456%' OR request_params LIKE '%Wrong@999%'"),
                "sys_log_oper.request_params 全表不得出现口令明文");
        assertEquals(1L, countSql("SELECT COUNT(*) FROM sys_log_oper WHERE uri = '/api/v1/auth/change-password' "
                + "AND result_code = 0"), "改密操作日志应落库 result_code=0");
        assertEquals(2L, countSql("SELECT COUNT(*) FROM sys_log_oper WHERE uri = '/api/v1/auth/login' "
                + "AND result_code = 40101"), "两次失败登录（口令错误 + 账号不存在）的操作日志都应落库 result_code=40101");
    }

    /** 查询：筛选、时间范围、分页、权限与非法时间。 */
    @Test
    @Order(3)
    void logQuerySupportsFiltersTimeRangePaginationAndPermission() throws Exception {
        String today = LocalDate.now().format(DateTimeFormatter.ISO_LOCAL_DATE);
        String yesterday = LocalDate.now().minusDays(1).format(DateTimeFormatter.ISO_LOCAL_DATE);
        String tomorrow = LocalDate.now().plusDays(1).format(DateTimeFormatter.ISO_LOCAL_DATE);

        // ---------- 登录日志 ----------
        Map<String, Object> page = loginLogs(ADMIN, params("username", "wang", "pageNum", "1", "pageSize", "1"));
        assertEquals(2L, total(page), "username 模糊匹配 wang 应为 2 条");
        assertEquals(1L, ((Number) page.get("pageNum")).longValue());
        assertEquals(1L, ((Number) page.get("pageSize")).longValue());
        assertEquals(1, list(page).size(), "pageSize=1 时本页只返回 1 条");
        Map<String, Object> page2 = loginLogs(ADMIN, params("username", "wang", "pageNum", "2", "pageSize", "1"));
        assertEquals(2L, total(page2), "第 2 页 total 仍为 2");
        assertEquals(1, list(page2).size(), "第 2 页返回剩下的 1 条");
        assertNotNull(page2.get("list"));

        assertEquals(2L, total(loginLogs(ADMIN, params("username", "wang.fang", "startTime", today, "endTime", today))),
                "仅日期应按天补齐：今天 00:00:00 ~ 23:59:59 命中");
        assertEquals(0L, total(loginLogs(ADMIN, params("username", "wang.fang", "startTime", yesterday, "endTime", yesterday))),
                "昨天的范围不应命中今天写入的日志");
        assertEquals(0L, total(loginLogs(ADMIN, params("username", "wang.fang", "startTime", tomorrow))),
                "startTime=明天 不应命中任何日志");
        assertEquals(2L, total(loginLogs(ADMIN, params("username", "wang.fang",
                "startTime", today + " 00:00:00", "endTime", today + " 23:59:59"))), "完整时间格式应可解析并命中");
        assertEquals(40001, code(loginLogsRaw(ADMIN, params("startTime", "not-a-time"))),
                "非法 startTime 应返回 40001 而不是 500");

        // ---------- 操作日志 ----------
        String roleA = "LOG_FILTER_A_" + System.nanoTime();
        String roleB = "LOG_FILTER_B_" + System.nanoTime();
        assertEquals(0, code(postJson("/api/v1/roles", ADMIN, role(roleA))), "新增角色 A 应成功");
        assertEquals(0, code(postJson("/api/v1/roles", ADMIN, role(roleB))), "新增角色 B 应成功");

        // operator 模糊匹配 operatorName；module 模糊匹配（角色 → 角色管理）
        assertEquals(3L, total(operLogs(ADMIN, params("operator", "管理员", "module", "角色", "pageSize", "100"))),
                "角色管理模块应有 3 条写日志（步骤 2 的 1 条 + 本步骤 2 条）");
        assertEquals(3L, total(operLogs(ADMIN, params("module", "角色", "pageSize", "100"))),
                "module 模糊匹配 角色 应命中 角色管理");
        assertEquals(0L, total(operLogs(ADMIN, params("operator", "不存在的操作人"))), "operator 不匹配时必须为空");
        assertEquals(0L, total(operLogs(ADMIN, params("module", "不存在的模块"))), "module 不匹配时必须为空");

        // keyword：匹配 requestParams，也匹配 uri
        assertEquals(1L, total(operLogs(ADMIN, params("keyword", roleA, "pageSize", "10"))), "keyword 应匹配 requestParams 中的角色编码");
        assertEquals(1L, total(operLogs(ADMIN, params("keyword", roleB, "pageSize", "10"))), "keyword 应匹配 requestParams 中的角色编码");
        assertEquals(3L, total(operLogs(ADMIN, params("keyword", "/api/v1/roles", "pageSize", "100"))), "keyword 应匹配 uri");

        // 分页 + 排序：按 created_time desc, id desc（最新创建的 roleB 排第一）
        Map<String, Object> operPage1 = operLogs(ADMIN, params("module", "角色管理", "pageNum", "1", "pageSize", "2"));
        assertEquals(3L, total(operPage1));
        assertEquals(2, list(operPage1).size(), "pageSize=2 时本页返回 2 条");
        assertTrue(String.valueOf(list(operPage1).get(0).get("requestParams")).contains(roleB), "最新一条应为 roleB");
        Map<String, Object> operPage2 = operLogs(ADMIN, params("module", "角色管理", "pageNum", "2", "pageSize", "2"));
        assertEquals(3L, total(operPage2));
        assertEquals(1, list(operPage2).size(), "第 2 页返回 1 条");
        assertTrue(String.valueOf(list(operPage2).get(0).get("requestParams")).contains("LOG_ROLE_"),
                "第 2 页应为步骤 2 最早写入的角色创建日志（LOG_ROLE_）");
        assertFalse(String.valueOf(list(operPage2).get(0).get("requestParams")).contains("LOG_FILTER_"),
                "本步骤的 roleA/roleB 应已出现在第 1 页");

        // 时间范围
        assertEquals(3L, total(operLogs(ADMIN, params("module", "角色管理", "startTime", today, "endTime", today, "pageSize", "100"))));
        assertEquals(0L, total(operLogs(ADMIN, params("module", "角色管理", "startTime", yesterday, "endTime", yesterday))));
        assertEquals(0L, total(operLogs(ADMIN, params("module", "角色管理", "endTime", yesterday))));
        assertEquals(40001, code(operLogsRaw(ADMIN, params("endTime", "2026/12/16"))), "非法 endTime 应返回 40001");

        // 权限：未登录 40100；无 system:user:list 的普通员工 40300（查询与导出同权限）
        assertEquals(40100, code(loginLogsRaw(null, params())), "未登录查询日志应 40100");
        assertEquals(40300, code(loginLogsRaw(WANG_FANG, params())), "普通员工查询登录日志应 40300");
        assertEquals(40300, code(operLogsRaw(WANG_FANG, params())), "普通员工查询操作日志应 40300");
    }

    /** 导出：Content-Type / BOM / 文件名 / 忽略分页 / CSV 转义。 */
    @Test
    @Order(4)
    void exportsReturnCsvWithBomEscapingAndIgnorePagination() throws Exception {
        MvcResult loginExport = mockMvc.perform(get("/api/v1/logs/login/export")
                .param("username", "wang.fang")
                .param("pageNum", "1").param("pageSize", "1")
                .header("Authorization", token(ADMIN))).andReturn();
        assertEquals(200, loginExport.getResponse().getStatus());
        String loginContentType = loginExport.getResponse().getContentType();
        assertNotNull(loginContentType);
        assertTrue(loginContentType.toLowerCase().startsWith("text/csv"), "Content-Type 应为 text/csv：" + loginContentType);
        assertTrue(loginContentType.toUpperCase().contains("UTF-8"), "Content-Type 应带 charset=UTF-8：" + loginContentType);
        assertEquals("attachment; filename=\"login-logs.csv\"",
                loginExport.getResponse().getHeader("Content-Disposition"), "Content-Disposition 应给出 login-logs.csv");
        byte[] loginBytes = loginExport.getResponse().getContentAsByteArray();
        assertTrue(loginBytes.length > 3, "导出内容不能为空");
        assertEquals((byte) 0xEF, loginBytes[0], "CSV 首字节应为 UTF-8 BOM");
        assertEquals((byte) 0xBB, loginBytes[1]);
        assertEquals((byte) 0xBF, loginBytes[2]);
        String loginCsv = new String(loginBytes, StandardCharsets.UTF_8);
        assertTrue(loginCsv.contains("账号") && loginCsv.contains("登录时间"), "CSV 表头应含字段名：" + loginCsv);
        assertTrue(loginCsv.contains("wang.fang"), "应导出王芳的登录日志");
        assertFalse(loginCsv.contains("Test@123"), "导出内容不得含口令明文");
        assertTrue(loginCsv.contains("\"LogApiTest-Agent/1.0 (Windows, Test)\""),
                "含逗号的 User-Agent 必须以双引号包裹：" + loginCsv);
        assertEquals(3, nonEmptyLines(loginCsv), "pageSize=1 应被忽略：表头 + 2 条数据");

        MvcResult operExport = mockMvc.perform(get("/api/v1/logs/oper/export")
                .param("module", "角色")
                .param("pageNum", "1").param("pageSize", "1")
                .header("Authorization", token(ADMIN))).andReturn();
        assertEquals(200, operExport.getResponse().getStatus());
        String operContentType = operExport.getResponse().getContentType();
        assertNotNull(operContentType);
        assertTrue(operContentType.toLowerCase().startsWith("text/csv"), "Content-Type 应为 text/csv：" + operContentType);
        assertEquals("attachment; filename=\"oper-logs.csv\"",
                operExport.getResponse().getHeader("Content-Disposition"), "Content-Disposition 应给出 oper-logs.csv");
        byte[] operBytes = operExport.getResponse().getContentAsByteArray();
        assertEquals((byte) 0xEF, operBytes[0], "CSV 首字节应为 UTF-8 BOM");
        assertEquals((byte) 0xBB, operBytes[1]);
        assertEquals((byte) 0xBF, operBytes[2]);
        String operCsv = new String(operBytes, StandardCharsets.UTF_8);
        assertTrue(operCsv.contains("请求参数") && operCsv.contains("模块"), "CSV 表头应含字段名：" + operCsv);
        assertTrue(operCsv.contains("roleCode"), "应导出 JSON 请求参数内容");
        assertTrue(operCsv.contains("{\"\"roleCode\"\""), "JSON 请求参数在 CSV 中应整体加双引号且内部引号翻倍：" + operCsv);
        assertTrue(operCsv.contains("LOG_FILTER_A_") && operCsv.contains("LOG_FILTER_B_"), "应导出角色模块全部写操作（忽略分页）");
        assertEquals(4, nonEmptyLines(operCsv), "pageSize=1 应被忽略：表头 + 3 条角色模块写日志");
        assertFalse(operCsv.contains("Test@123") || operCsv.contains("NewPass@456"), "导出内容不得含口令明文");
    }

    // ==================== 测试辅助 ====================

    private Map<String, Object> login(String username, String password, String xff, String agent) throws Exception {
        Map<String, Object> req = mapOf("username", username, "password", password);
        MvcResult result = mockMvc.perform(post("/api/v1/auth/login")
                .header("X-Forwarded-For", xff)
                .header("User-Agent", agent)
                .contentType(MediaType.APPLICATION_JSON)
                .content(JsonUtils.toJson(req))).andReturn();
        return body(result);
    }

    private Map<String, Object> loginLogs(long userId, Map<String, String> query) throws Exception {
        Map<String, Object> resp = loginLogsRaw(userId, query);
        assertEquals(0, code(resp), "登录日志查询应成功：" + resp);
        return data(resp);
    }

    private Map<String, Object> loginLogsRaw(Long userId, Map<String, String> query) throws Exception {
        MockHttpServletRequestBuilder builder = get("/api/v1/logs/login");
        for (Map.Entry<String, String> entry : query.entrySet()) {
            builder.param(entry.getKey(), entry.getValue());
        }
        if (userId != null) {
            builder.header("Authorization", token(userId.longValue()));
        }
        return body(mockMvc.perform(builder).andReturn());
    }

    private Map<String, Object> operLogs(long userId, Map<String, String> query) throws Exception {
        Map<String, Object> resp = operLogsRaw(userId, query);
        assertEquals(0, code(resp), "操作日志查询应成功：" + resp);
        return data(resp);
    }

    private Map<String, Object> operLogsRaw(Long userId, Map<String, String> query) throws Exception {
        MockHttpServletRequestBuilder builder = get("/api/v1/logs/oper");
        for (Map.Entry<String, String> entry : query.entrySet()) {
            builder.param(entry.getKey(), entry.getValue());
        }
        if (userId != null) {
            builder.header("Authorization", token(userId.longValue()));
        }
        return body(mockMvc.perform(builder).andReturn());
    }

    private Map<String, Object> role(String roleCode) {
        Map<String, Object> req = new LinkedHashMap<String, Object>();
        req.put("roleCode", roleCode);
        req.put("roleName", "日志测试角色");
        req.put("dataScope", Integer.valueOf(4));
        req.put("remark", "log api test, with comma and \"quotes\"");
        return req;
    }

    private Map<String, Object> postJson(String path, long userId, Object req) throws Exception {
        MvcResult result = mockMvc.perform(post(path)
                .header("Authorization", token(userId))
                .contentType(MediaType.APPLICATION_JSON)
                .content(JsonUtils.toJson(req))).andReturn();
        return body(result);
    }

    private Map<String, Object> body(MvcResult result) throws Exception {
        return JsonUtils.parseMap(result.getResponse().getContentAsString());
    }

    private String token(long userId) {
        String username;
        if (userId == ADMIN) {
            username = "admin";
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

    @SuppressWarnings("unchecked")
    private Map<String, Object> mapOf(Object... keyValues) {
        Map<String, Object> map = new LinkedHashMap<String, Object>();
        for (int i = 0; i + 1 < keyValues.length; i += 2) {
            map.put((String) keyValues[i], keyValues[i + 1]);
        }
        return map;
    }

    private long nonEmptyLines(String csv) {
        List<String> lines = new ArrayList<String>(Arrays.asList(csv.split("\r\n")));
        long count = 0L;
        for (String line : lines) {
            if (!line.isEmpty()) {
                count++;
            }
        }
        return count;
    }

    private long countSql(String sql) throws Exception {
        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql);
             ResultSet resultSet = statement.executeQuery()) {
            resultSet.next();
            return resultSet.getLong(1);
        }
    }
}
