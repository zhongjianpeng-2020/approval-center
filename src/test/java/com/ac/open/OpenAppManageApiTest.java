package com.ac.open;

import com.ac.common.security.TokenService;
import com.ac.common.util.JsonUtils;
import com.ac.open.entity.OpenApp;
import com.ac.open.mapper.OpenAppMapper;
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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.fail;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/**
 * 开放应用管理新增能力契约测试（修改应用信息 + 重新启用已停用应用），共 5 例：
 * 1) PUT /api/v1/open-apps/{id} 修改 appName / callbackUrl / remark，GET 列表回读生效；
 *    body 中的 appKey / appSecret 被忽略，DB 中两者不变；空 callbackUrl / remark 清成 null；
 * 2) 校验与新建一致：非法 callbackUrl / 空 appName / 超长 appName → 40001，且不改动已有数据；
 * 3) 停用后 POST /{id}/enable 恢复 status=1（列表回读），已启用再次 enable 幂等成功；
 * 4) 修改 / 启用不存在的应用 → 40400；
 * 5) 非管理员（无 system:user:list）→ 40300。
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:ac_open_manage_test;MODE=MySQL;DATABASE_TO_UPPER=FALSE;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "app.task.timeout.sched.enabled=false",
        "app.open.callback.sched.enabled=false",
        "app.open.initiator-user-id=1001"
})
@AutoConfigureMockMvc
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class OpenAppManageApiTest {

    private static final long ADMIN = 1001L;
    /** 张雷：FLOW_ADMIN 角色，不含 system:user:list */
    private static final long NON_ADMIN = 1002L;
    private static final String APP_KEY = "manage-app";
    private static final String MISSING_ID = "900000000000000001";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private TokenService tokenService;

    @Autowired
    private OpenAppMapper openAppMapper;

    private static String appId;
    private static String originalSecret;

    /** 1) 修改 appName / callbackUrl / remark 后列表回读生效；appKey / appSecret 被忽略且不变；可空字段可清空。 */
    @Test
    @Order(1)
    void updateAppInfoTakesEffectInList() throws Exception {
        Map<String, Object> created = createApp(APP_KEY, "待修改应用", "http://127.0.0.1:9999/cb", "初始备注");
        appId = String.valueOf(created.get("id"));
        originalSecret = String.valueOf(created.get("appSecret"));

        Map<String, Object> req = new LinkedHashMap<String, Object>();
        req.put("appName", "已修改应用");
        req.put("callbackUrl", "https://example.com/new-cb");
        req.put("remark", "新备注");
        // appKey / appSecret 不可通过修改接口变更：body 中即使传入也必须忽略
        req.put("appKey", "hacked-key");
        req.put("appSecret", "hacked-secret");
        Map<String, Object> updated = body(mockMvc.perform(put("/api/v1/open-apps/" + appId)
                .header("Authorization", adminToken())
                .contentType(MediaType.APPLICATION_JSON)
                .content(JsonUtils.toJson(req))).andReturn());
        assertEquals(0, code(updated), "修改应用应成功：" + updated);
        assertNull(updated.get("data"), "修改接口 data 必须为 null：" + updated);

        Map<String, Object> row = listRow(appId);
        assertEquals("已修改应用", row.get("appName"), "appName 应回读为修改后的值");
        assertEquals("https://example.com/new-cb", row.get("callbackUrl"), "callbackUrl 应回读生效");
        assertEquals("新备注", row.get("remark"), "remark 应回读生效");
        assertEquals(APP_KEY, row.get("appKey"), "appKey 不可修改");
        assertEquals(1, ((Number) row.get("status")).intValue(), "修改不应改变状态");
        assertFalse(row.containsKey("appSecret"), "列表不返回 appSecret");

        OpenApp stored = openAppMapper.selectById(Long.valueOf(appId));
        assertNotNull(stored, "应用必须仍在库中");
        assertEquals(APP_KEY, stored.getAppKey(), "DB 中 appKey 不可修改");
        assertEquals(originalSecret, stored.getAppSecret(), "appSecret 不可通过修改接口变更");

        // callbackUrl / remark 可空：传空串应清成 null
        Map<String, Object> clearing = new LinkedHashMap<String, Object>();
        clearing.put("appName", "已修改应用");
        clearing.put("callbackUrl", "");
        clearing.put("remark", "");
        Map<String, Object> cleared = body(mockMvc.perform(put("/api/v1/open-apps/" + appId)
                .header("Authorization", adminToken())
                .contentType(MediaType.APPLICATION_JSON)
                .content(JsonUtils.toJson(clearing))).andReturn());
        assertEquals(0, code(cleared), "清空可空字段应成功：" + cleared);
        Map<String, Object> clearedRow = listRow(appId);
        assertNull(clearedRow.get("callbackUrl"), "callbackUrl 应被清空：" + clearedRow);
        assertNull(clearedRow.get("remark"), "remark 应被清空：" + clearedRow);
        assertEquals("已修改应用", clearedRow.get("appName"));
    }

    /** 2) 非法 callbackUrl / 空 appName / 超长 appName → 40001，且不得改动已有数据。 */
    @Test
    @Order(2)
    void invalidUpdateIsRejected40001() throws Exception {
        Map<String, Object> badUrl = new LinkedHashMap<String, Object>();
        badUrl.put("appName", "非法回调");
        badUrl.put("callbackUrl", "ftp://example.com/cb");
        assertUpdateCode(badUrl, 40001, "非法 callbackUrl");

        Map<String, Object> emptyName = new LinkedHashMap<String, Object>();
        emptyName.put("appName", "   ");
        emptyName.put("callbackUrl", "https://example.com/cb");
        assertUpdateCode(emptyName, 40001, "空 appName");

        Map<String, Object> longName = new LinkedHashMap<String, Object>();
        longName.put("appName", repeat("名", 101));
        assertUpdateCode(longName, 40001, "超长 appName");

        Map<String, Object> row = listRow(appId);
        assertEquals("已修改应用", row.get("appName"), "校验失败不得修改 appName");
        assertNull(row.get("callbackUrl"), "校验失败不得修改 callbackUrl");
    }

    /** 3) 停用后 enable 恢复 status=1（列表回读）；已是启用状态再调也成功（幂等）。 */
    @Test
    @Order(3)
    void disableThenEnableRestoresStatusAndIsIdempotent() throws Exception {
        Map<String, Object> created = createApp("toggle-app", "待启停应用", "http://127.0.0.1:9999/cb", "启停用例");
        String id = String.valueOf(created.get("id"));

        Map<String, Object> disabled = body(mockMvc.perform(post("/api/v1/open-apps/" + id + "/disable")
                .header("Authorization", adminToken())).andReturn());
        assertEquals(0, code(disabled), "停用应成功：" + disabled);
        assertEquals(0, ((Number) listRow(id).get("status")).intValue(), "停用后列表 status=0");

        Map<String, Object> enabled = body(mockMvc.perform(post("/api/v1/open-apps/" + id + "/enable")
                .header("Authorization", adminToken())).andReturn());
        assertEquals(0, code(enabled), "启用应成功：" + enabled);
        assertNull(enabled.get("data"), "启用接口 data 必须为 null：" + enabled);
        assertEquals(1, ((Number) listRow(id).get("status")).intValue(), "启用后列表 status 恢复 1");

        Map<String, Object> again = body(mockMvc.perform(post("/api/v1/open-apps/" + id + "/enable")
                .header("Authorization", adminToken())).andReturn());
        assertEquals(0, code(again), "已启用再次 enable 应幂等成功：" + again);
        assertNull(again.get("data"), "幂等启用 data 必须为 null：" + again);
        assertEquals(1, ((Number) listRow(id).get("status")).intValue(), "重复启用后 status 仍为 1");
    }

    /** 4) 修改 / 启用不存在的应用 → 40400。 */
    @Test
    @Order(4)
    void updateOrEnableMissingIdIs40400() throws Exception {
        Map<String, Object> req = new LinkedHashMap<String, Object>();
        req.put("appName", "不存在应用");
        Map<String, Object> upd = body(mockMvc.perform(put("/api/v1/open-apps/" + MISSING_ID)
                .header("Authorization", adminToken())
                .contentType(MediaType.APPLICATION_JSON)
                .content(JsonUtils.toJson(req))).andReturn());
        assertEquals(40400, code(upd), "修改不存在应用必须 40400：" + upd);

        Map<String, Object> en = body(mockMvc.perform(post("/api/v1/open-apps/" + MISSING_ID + "/enable")
                .header("Authorization", adminToken())).andReturn());
        assertEquals(40400, code(en), "启用不存在应用必须 40400：" + en);
    }

    /** 5) 非管理员（无 system:user:list）→ 40300，且不改动数据。 */
    @Test
    @Order(5)
    void nonAdminIsForbidden40300() throws Exception {
        Map<String, Object> req = new LinkedHashMap<String, Object>();
        req.put("appName", "越权修改");
        req.put("callbackUrl", "https://evil.example.com/cb");
        Map<String, Object> upd = body(mockMvc.perform(put("/api/v1/open-apps/" + appId)
                .header("Authorization", nonAdminToken())
                .contentType(MediaType.APPLICATION_JSON)
                .content(JsonUtils.toJson(req))).andReturn());
        assertEquals(40300, code(upd), "非管理员修改应用必须 40300：" + upd);

        Map<String, Object> en = body(mockMvc.perform(post("/api/v1/open-apps/" + appId + "/enable")
                .header("Authorization", nonAdminToken())).andReturn());
        assertEquals(40300, code(en), "非管理员启用应用必须 40300：" + en);

        Map<String, Object> dis = body(mockMvc.perform(post("/api/v1/open-apps/" + appId + "/disable")
                .header("Authorization", nonAdminToken())).andReturn());
        assertEquals(40300, code(dis), "非管理员停用应用必须 40300：" + dis);

        Map<String, Object> row = listRow(appId);
        assertEquals("已修改应用", row.get("appName"), "越权请求不得修改应用");
        assertEquals(1, ((Number) row.get("status")).intValue(), "越权请求不得改变状态");
    }

    // ------------------------------------------------------------------ helpers

    private Map<String, Object> createApp(String appKey, String appName, String callbackUrl, String remark)
            throws Exception {
        Map<String, Object> req = new LinkedHashMap<String, Object>();
        req.put("appKey", appKey);
        req.put("appName", appName);
        if (callbackUrl != null) {
            req.put("callbackUrl", callbackUrl);
        }
        if (remark != null) {
            req.put("remark", remark);
        }
        Map<String, Object> resp = body(mockMvc.perform(post("/api/v1/open-apps")
                .header("Authorization", adminToken())
                .contentType(MediaType.APPLICATION_JSON)
                .content(JsonUtils.toJson(req))).andReturn());
        assertEquals(0, code(resp), "创建应用应成功：" + resp);
        return data(resp);
    }

    private void assertUpdateCode(Map<String, Object> req, int expected, String label) throws Exception {
        Map<String, Object> resp = body(mockMvc.perform(put("/api/v1/open-apps/" + appId)
                .header("Authorization", adminToken())
                .contentType(MediaType.APPLICATION_JSON)
                .content(JsonUtils.toJson(req))).andReturn());
        assertEquals(expected, code(resp), label + " 必须 " + expected + "：" + resp);
    }

    private Map<String, Object> listRow(String id) throws Exception {
        Map<String, Object> listResp = body(mockMvc.perform(get("/api/v1/open-apps")
                .header("Authorization", adminToken())).andReturn());
        assertEquals(0, code(listResp), "列表应成功：" + listResp);
        List<Map<String, Object>> rows = listData(data(listResp));
        for (Map<String, Object> row : rows) {
            if (id.equals(String.valueOf(row.get("id")))) {
                return row;
            }
        }
        fail("列表未找到应用 id=" + id + "，实际行：" + rows);
        return null;
    }

    private String adminToken() {
        return "Bearer " + tokenService.issue(Long.valueOf(ADMIN), "admin");
    }

    private String nonAdminToken() {
        return "Bearer " + tokenService.issue(Long.valueOf(NON_ADMIN), "zhang.lei");
    }

    private static String repeat(String value, int times) {
        StringBuilder builder = new StringBuilder(value.length() * times);
        for (int i = 0; i < times; i++) {
            builder.append(value);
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
}
