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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * 草稿保存与恢复契约测试（P1 FR-APV-03）。
 *
 * <p>场景：真实 Spring 上下文 + 真实 H2 内存库（data.sql 全新装载）+ 真实鉴权拦截器。</p>
 * 1) 新建草稿：flowCode=leave_flow，title 留空默认「未命名草稿」；flowName/formCode 从 flow_model 取；data.id 为字符串；
 * 2) 更新草稿：带 id 再次 POST 更新同一行（不新增行），详情回显新标题与 formData；
 * 3) 列表：只返回自己的草稿，按 updated_time desc；列表项不含 formData；keyword 模糊匹配 title 与 flowName；
 * 4) 详情：formData 反序列化为对象返回；不存在 40400；
 * 5) 删除：逻辑删除，之后详情 40400、列表不再出现；
 * 6) 别人的草稿：查看 / 更新 / 删除均 40300，且不出现在自己的列表；
 * 7) 未发布/不存在的流程 61001，flowCode 为空 40001；
 * 8) 提交带 draftId：实例创建成功且草稿被逻辑删除；draftId 传数字也可；别人的 draftId 忽略不阻断提交；
 * 9) 清理任务：updated_time 超过 30 天的草稿被逻辑删除，未超期的不受影响。
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:ac_draft_test;MODE=MySQL;DATABASE_TO_UPPER=FALSE;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver"
})
@AutoConfigureMockMvc
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class DraftApiTest {

    private static final long ADMIN = 1001L;
    private static final long ZHANG_LEI = 1002L;
    private static final long LI_NA = 1003L;
    private static final long WANG_FANG = 1004L;

    private static String draftId;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private TokenService tokenService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    /** 1) 新建：默认标题 + flowName/formCode 来自 flow_model + formData 原样回显。 */
    @Test
    @Order(1)
    void createDraftDefaultsTitleAndDerivesFlowInfo() throws Exception {
        Map<String, Object> formData = formData(2);
        Map<String, Object> req = new LinkedHashMap<String, Object>();
        req.put("flowCode", "leave_flow");
        req.put("title", "   ");
        req.put("formData", formData);
        Map<String, Object> resp = call(post("/api/v1/drafts"), req, WANG_FANG);
        assertEquals(0, code(resp), "新建草稿应成功：" + resp);
        Object id = data(resp).get("id");
        assertTrue(id instanceof String, "草稿 id 必须以字符串返回：" + id);
        draftId = String.valueOf(id);
        assertNotNull(draftId);

        Map<String, Object> detailResp = call(get("/api/v1/drafts/" + draftId), null, WANG_FANG);
        assertEquals(0, code(detailResp), "详情应成功：" + detailResp);
        Map<String, Object> detail = data(detailResp);
        assertEquals(draftId, String.valueOf(detail.get("id")));
        assertEquals("leave_flow", detail.get("flowCode"));
        assertEquals("请假审批", detail.get("flowName"), "flowName 应从 flow_model 取");
        assertEquals("leave_form", detail.get("formCode"), "formCode 应从 flow_model 取");
        assertEquals("未命名草稿", detail.get("title"), "title 为空默认「未命名草稿」");
        assertTrue(detail.get("formData") instanceof Map, "formData 必须反序列化为对象返回：" + detail);
        assertEquals(2, ((Number) ((Map<String, Object>) detail.get("formData")).get("days")).intValue());
        assertNotNull(detail.get("createTime"));
        assertNotNull(detail.get("updateTime"));
    }

    /** 2) 更新：带 id 再 POST 更新同一行，不新增行；校验归属。 */
    @Test
    @Order(2)
    void updateDraftReusesSameRow() throws Exception {
        Map<String, Object> req = new LinkedHashMap<String, Object>();
        req.put("id", draftId);
        req.put("flowCode", "leave_flow");
        req.put("title", "草稿验证-已更新");
        req.put("formData", formData(5));
        Map<String, Object> resp = call(post("/api/v1/drafts"), req, WANG_FANG);
        assertEquals(0, code(resp), "更新草稿应成功：" + resp);
        assertEquals(draftId, String.valueOf(data(resp).get("id")), "更新后 id 不变");

        Map<String, Object> detail = data(call(get("/api/v1/drafts/" + draftId), null, WANG_FANG));
        assertEquals("草稿验证-已更新", detail.get("title"));
        assertEquals(5, ((Number) ((Map<String, Object>) detail.get("formData")).get("days")).intValue());
        assertEquals(1L, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM flow_draft WHERE user_id = ? AND deleted = 0", Long.class, WANG_FANG),
                "更新不应新增草稿行");
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT version_no FROM flow_draft WHERE id = ?", Integer.class, Long.valueOf(draftId)).intValue(),
                "更新一次 version_no 应为 1");

        // 别人的 id：更新别人草稿 40300
        Map<String, Object> steal = new LinkedHashMap<String, Object>();
        steal.put("id", draftId);
        steal.put("flowCode", "leave_flow");
        steal.put("title", "越权更新");
        steal.put("formData", formData(1));
        Map<String, Object> stealResp = call(post("/api/v1/drafts"), steal, ZHANG_LEI);
        assertEquals(40300, code(stealResp), "更新他人草稿必须 40300：" + stealResp);
        assertEquals("草稿验证-已更新", data(call(get("/api/v1/drafts/" + draftId), null, WANG_FANG)).get("title"),
                "越权更新失败不得改动草稿");
    }

    /** 3) 列表：仅本人、updated_time desc、列表不含 formData、keyword 模糊匹配 title / flowName。 */
    @Test
    @Order(3)
    void listDraftsOnlyOwnAndSupportsKeyword() throws Exception {
        Map<String, Object> second = new LinkedHashMap<String, Object>();
        second.put("flowCode", "leave_flow");
        second.put("title", "周报草稿-列表关键字");
        second.put("formData", formData(1));
        Map<String, Object> secondResp = call(post("/api/v1/drafts"), second, WANG_FANG);
        assertEquals(0, code(secondResp), "第二份草稿应成功：" + secondResp);
        // 另一用户（张雷）的草稿不应出现在王芳列表
        Map<String, Object> other = new LinkedHashMap<String, Object>();
        other.put("flowCode", "leave_flow");
        other.put("title", "张雷的草稿");
        other.put("formData", formData(3));
        assertEquals(0, code(call(post("/api/v1/drafts"), other, ZHANG_LEI)));

        Map<String, Object> resp = call(get("/api/v1/drafts").param("pageNum", "1").param("pageSize", "10"), null, WANG_FANG);
        assertEquals(0, code(resp), "列表应成功：" + resp);
        Map<String, Object> page = data(resp);
        List<Map<String, Object>> list = list(page.get("list"));
        assertEquals(2L, ((Number) page.get("total")).longValue(), "王芳应正好 2 份草稿：" + list);
        for (Map<String, Object> row : list) {
            assertFalse(row.containsKey("formData"), "列表不应返回 formData：" + row);
            assertEquals("leave_flow", row.get("flowCode"));
            assertEquals("请假审批", row.get("flowName"));
            assertEquals("leave_form", row.get("formCode"));
            assertNotNull(row.get("updateTime"));
        }
        assertEquals("周报草稿-列表关键字", list.get(0).get("title"), "按 updated_time desc，最新保存的排前");
        assertEquals(1L, ((Number) page.get("pageNum")).longValue());
        assertEquals(10L, ((Number) page.get("pageSize")).longValue());

        // keyword 匹配 title
        Map<String, Object> byTitle = data(call(get("/api/v1/drafts").param("keyword", "列表关键字"), null, WANG_FANG));
        assertEquals(1L, ((Number) byTitle.get("total")).longValue(), "keyword 应匹配 title：" + byTitle);
        assertEquals("周报草稿-列表关键字", list(byTitle.get("list")).get(0).get("title"));
        // keyword 匹配 flowName（所有草稿 flowName=请假审批）
        Map<String, Object> byFlowName = data(call(get("/api/v1/drafts").param("keyword", "请假审批"), null, WANG_FANG));
        assertEquals(2L, ((Number) byFlowName.get("total")).longValue(), "keyword 应匹配 flowName：" + byFlowName);
        // 不匹配
        Map<String, Object> none = data(call(get("/api/v1/drafts").param("keyword", "不存在的关键字"), null, WANG_FANG));
        assertEquals(0L, ((Number) none.get("total")).longValue());
        // 分页
        Map<String, Object> page2 = data(call(get("/api/v1/drafts").param("pageNum", "2").param("pageSize", "1"), null, WANG_FANG));
        assertEquals(2L, ((Number) page2.get("total")).longValue());
        assertEquals(1, list(page2.get("list")).size());
    }

    /** 4) 详情：不存在 40400；别人草稿 40300；未发布流程 61001；flowCode 为空 40001。 */
    @Test
    @Order(4)
    void detailAndValidationErrors() throws Exception {
        assertEquals(40400, code(call(get("/api/v1/drafts/999999999"), null, WANG_FANG)),
                "不存在的草稿详情 40400");
        Map<String, Object> other = new LinkedHashMap<String, Object>();
        other.put("flowCode", "leave_flow");
        other.put("title", "张雷的草稿");
        other.put("formData", formData(3));
        Map<String, Object> otherResp = call(post("/api/v1/drafts"), other, ZHANG_LEI);
        String otherId = String.valueOf(data(otherResp).get("id"));
        assertEquals(40300, code(call(get("/api/v1/drafts/" + otherId), null, WANG_FANG)),
                "查看他人草稿必须 40300");
        assertEquals(40300, code(call(delete("/api/v1/drafts/" + otherId), null, WANG_FANG)),
                "删除他人草稿必须 40300");
        assertEquals(0, code(call(get("/api/v1/drafts/" + otherId), null, ZHANG_LEI)),
                "本人读取自己的草稿应成功");

        // 未发布流程：61001
        Map<String, Object> unpublished = new LinkedHashMap<String, Object>();
        unpublished.put("flowCode", "not_published_flow");
        unpublished.put("title", "未发布流程草稿");
        unpublished.put("formData", formData(1));
        Map<String, Object> unpublishedResp = call(post("/api/v1/drafts"), unpublished, WANG_FANG);
        assertEquals(61001, code(unpublishedResp), "未发布/不存在流程必须 61001：" + unpublishedResp);

        // flowCode 为空：40001
        Map<String, Object> noFlow = new LinkedHashMap<String, Object>();
        noFlow.put("title", "缺少流程编码");
        noFlow.put("formData", formData(1));
        assertEquals(40001, code(call(post("/api/v1/drafts"), noFlow, WANG_FANG)), "flowCode 为空必须 40001");

        // 不存在的 id 更新：40400
        Map<String, Object> missing = new LinkedHashMap<String, Object>();
        missing.put("id", "999999999");
        missing.put("flowCode", "leave_flow");
        missing.put("title", "不存在的草稿");
        assertEquals(40400, code(call(post("/api/v1/drafts"), missing, WANG_FANG)),
                "更新不存在的草稿必须 40400");

        // 未登录：40100
        MvcResult anon = mockMvc.perform(get("/api/v1/drafts")).andReturn();
        assertEquals(40100, code(JsonUtils.parseMap(anon.getResponse().getContentAsString())), "未登录应 40100");
    }

    /** 5) 删除：逻辑删除；之后详情 40400、列表不再出现。 */
    @Test
    @Order(5)
    void deleteDraftIsLogicalAndDisappears() throws Exception {
        Map<String, Object> req = new LinkedHashMap<String, Object>();
        req.put("flowCode", "leave_flow");
        req.put("title", "待删除草稿");
        req.put("formData", formData(1));
        String id = String.valueOf(data(call(post("/api/v1/drafts"), req, LI_NA)).get("id"));

        assertEquals(0, code(call(delete("/api/v1/drafts/" + id), null, LI_NA)), "删除本人草稿应成功");
        assertEquals(40400, code(call(get("/api/v1/drafts/" + id), null, LI_NA)), "删除后详情 40400");
        assertEquals(40400, code(call(delete("/api/v1/drafts/" + id), null, LI_NA)), "重复删除 40400");
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT deleted FROM flow_draft WHERE id = ?", Integer.class, Long.valueOf(id)).intValue(),
                "删除必须是逻辑删除（deleted=1）");
        Map<String, Object> list = data(call(get("/api/v1/drafts").param("keyword", "待删除草稿"), null, LI_NA));
        assertEquals(0L, ((Number) list.get("total")).longValue(), "删除后列表不应出现");
    }

    /** 8a) 提交带字符串 draftId：实例创建成功且草稿被逻辑删除（同一事务）。 */
    @Test
    @Order(6)
    void submitWithDraftIdDeletesDraftAfterInstanceCreated() throws Exception {
        Map<String, Object> draftReq = new LinkedHashMap<String, Object>();
        draftReq.put("flowCode", "leave_flow");
        draftReq.put("title", "提交前草稿-" + System.nanoTime());
        draftReq.put("formData", formData(2));
        String id = String.valueOf(data(call(post("/api/v1/drafts"), draftReq, WANG_FANG)).get("id"));
        assertEquals(0, code(call(get("/api/v1/drafts/" + id), null, WANG_FANG)), "提交前草稿应存在");

        Map<String, Object> submit = new LinkedHashMap<String, Object>();
        submit.put("flowCode", "leave_flow");
        submit.put("title", "草稿提交生成实例-" + System.nanoTime());
        submit.put("formData", formData(2));
        submit.put("draftId", id);
        Map<String, Object> submitResp = call(post("/api/v1/instances"), submit, WANG_FANG);
        assertEquals(0, code(submitResp), "带 draftId 提交应成功：" + submitResp);
        assertNotNull(data(submitResp).get("instanceId"));
        assertEquals(40400, code(call(get("/api/v1/drafts/" + id), null, WANG_FANG)), "提交成功后草稿应被清理");
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT deleted FROM flow_draft WHERE id = ?", Integer.class, Long.valueOf(id)).intValue(),
                "草稿必须是逻辑删除");
        Map<String, Object> list = data(call(get("/api/v1/drafts").param("pageSize", "100"), null, WANG_FANG));
        for (Map<String, Object> row : list(list.get("list"))) {
            assertFalse(id.equals(String.valueOf(row.get("id"))), "清理后的草稿不应再出现在列表");
        }
    }

    /** 8b) draftId 传数字也可；别人的 draftId 忽略不阻断提交。 */
    @Test
    @Order(7)
    void submitAcceptsNumericDraftIdAndIgnoresOthersDraft() throws Exception {
        Map<String, Object> draftReq = new LinkedHashMap<String, Object>();
        draftReq.put("flowCode", "leave_flow");
        draftReq.put("title", "数字 draftId 草稿");
        draftReq.put("formData", formData(2));
        String id = String.valueOf(data(call(post("/api/v1/drafts"), draftReq, WANG_FANG)).get("id"));

        Map<String, Object> submit = new LinkedHashMap<String, Object>();
        submit.put("flowCode", "leave_flow");
        submit.put("title", "数字 draftId 提交-" + System.nanoTime());
        submit.put("formData", formData(2));
        submit.put("draftId", Long.valueOf(id));
        assertEquals(0, code(call(post("/api/v1/instances"), submit, WANG_FANG)), "draftId 传数字应成功");
        assertEquals(40400, code(call(get("/api/v1/drafts/" + id), null, WANG_FANG)), "数字 draftId 同样清理草稿");

        // 王芳的草稿，由张雷提交时带该 draftId：不属于自己 → 忽略，不阻断提交；草稿保留
        Map<String, Object> keptReq = new LinkedHashMap<String, Object>();
        keptReq.put("flowCode", "leave_flow");
        keptReq.put("title", "别人 draftId 不清理草稿");
        keptReq.put("formData", formData(2));
        String keptId = String.valueOf(data(call(post("/api/v1/drafts"), keptReq, WANG_FANG)).get("id"));

        Map<String, Object> submitByOther = new LinkedHashMap<String, Object>();
        submitByOther.put("flowCode", "leave_flow");
        submitByOther.put("title", "张雷带王芳 draftId-" + System.nanoTime());
        submitByOther.put("formData", formData(2));
        submitByOther.put("draftId", keptId);
        Map<String, Object> resp = call(post("/api/v1/instances"), submitByOther, ZHANG_LEI);
        assertEquals(0, code(resp), "别人的 draftId 应忽略不阻断提交：" + resp);
        assertEquals(0, code(call(get("/api/v1/drafts/" + keptId), null, WANG_FANG)),
                "不属于提交人的草稿不得被清理");
    }

    /** 9) 清理任务：updated_time 超过 30 天的草稿被逻辑删除，未超期的不受影响。 */
    @Test
    @Order(8)
    void expiredDraftsAreCleaned() throws Exception {
        Map<String, Object> old = new LinkedHashMap<String, Object>();
        old.put("flowCode", "leave_flow");
        old.put("title", "超期草稿-31天前");
        old.put("formData", formData(1));
        String oldId = String.valueOf(data(call(post("/api/v1/drafts"), old, WANG_FANG)).get("id"));
        Map<String, Object> fresh = new LinkedHashMap<String, Object>();
        fresh.put("flowCode", "leave_flow");
        fresh.put("title", "未超期草稿-今天");
        fresh.put("formData", formData(1));
        String freshId = String.valueOf(data(call(post("/api/v1/drafts"), fresh, WANG_FANG)).get("id"));

        jdbcTemplate.update("UPDATE flow_draft SET updated_time = ? WHERE id = ?",
                Timestamp.valueOf(LocalDateTime.now().minusDays(31)), Long.valueOf(oldId));
        int cleaned = draftServiceCleanExpired();
        assertTrue(cleaned >= 1, "应至少清理 1 条超期草稿：" + cleaned);
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT deleted FROM flow_draft WHERE id = ?", Integer.class, Long.valueOf(oldId)).intValue(),
                "超期草稿必须被逻辑删除");
        assertEquals(0, jdbcTemplate.queryForObject(
                "SELECT deleted FROM flow_draft WHERE id = ?", Integer.class, Long.valueOf(freshId)).intValue(),
                "未超期草稿不得被清理");
        assertEquals(0, code(call(get("/api/v1/drafts/" + freshId), null, WANG_FANG)), "未超期草稿仍可读取");
    }

    @Autowired
    private com.ac.flow.draft.service.DraftService draftService;

    private int draftServiceCleanExpired() {
        return draftService.cleanExpired(30);
    }

    // ==================== 辅助 ====================

    private Map<String, Object> formData(int days) {
        Map<String, Object> formData = new LinkedHashMap<String, Object>();
        formData.put("leaveType", "annual");
        formData.put("startDate", "2026-12-15");
        formData.put("endDate", "2026-12-16");
        formData.put("days", Integer.valueOf(days));
        formData.put("reason", "草稿契约用例");
        return formData;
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
}
