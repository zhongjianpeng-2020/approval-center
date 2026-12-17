package com.ac.system;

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

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * 修改口令契约测试（POST /api/v1/auth/change-password，真实 Spring 上下文 + 真实 H2 + 真实鉴权拦截器）。
 *
 * <p>覆盖：</p>
 * 1) 改密成功 data:null，旧口令登录 40101、新口令登录成功（新盐重新计算摘要写回 sys_user）；
 * 2) 原密码不正确 → 40001「原密码不正确」，且原口令仍可登录；
 * 3) 弱口令 → 40001：长度不满足 8-32 / 字符类别不足三类，msg 说明长度问题或缺哪类；
 * 4) 新口令与原口令相同 → 40001「新口令不能与原口令相同」；
 * 5) 未登录 → 40100。
 *
 * <p>用例 1 把 admin 口令改为 NewPass@456，后续用例使用其他演示账号，互不影响（独立内存库）。</p>
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:ac_change_password_test;MODE=MySQL;DATABASE_TO_UPPER=FALSE;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver"
})
@AutoConfigureMockMvc
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class ChangePasswordApiTest {

    @Autowired
    private MockMvc mockMvc;

    /** 成功：返回 data:null；旧口令失效，新口令可登录。 */
    @Test
    @Order(1)
    void changePasswordSuccessThenLoginWithNewPassword() throws Exception {
        String token = login("admin", "Admin@123");
        Map<String, Object> resp = changePassword(token, "Admin@123", "NewPass@456");
        assertEquals(0, code(resp), "改密应成功：" + resp);
        assertNull(resp.get("data"), "改密成功 data 必须为 null：" + resp);

        Map<String, Object> oldLogin = loginRaw("admin", "Admin@123");
        assertEquals(40101, code(oldLogin), "旧口令登录必须 40101：" + oldLogin);
        Map<String, Object> newLogin = loginRaw("admin", "NewPass@456");
        assertEquals(0, code(newLogin), "新口令登录应成功：" + newLogin);
        assertNotNull(data(newLogin).get("token"), "新口令登录必须返回 token");
    }

    /** 原密码错误 → 40001「原密码不正确」。 */
    @Test
    @Order(2)
    void wrongOldPasswordIsRejected() throws Exception {
        String token = login("zhang.lei", "Test@123");
        Map<String, Object> resp = changePassword(token, "Wrong@123", "NewPass@456");
        assertEquals(40001, code(resp), "原密码错误必须 40001：" + resp);
        assertEquals("原密码不正确", resp.get("msg"), "msg 必须为 原密码不正确");
        assertEquals(0, code(loginRaw("zhang.lei", "Test@123")), "改密失败后原口令必须仍可登录");
    }

    /** 弱口令 → 40001，msg 说明长度问题或缺哪类字符。 */
    @Test
    @Order(3)
    void weakNewPasswordIsRejectedWithReason() throws Exception {
        String token = login("wang.fang", "Test@123");

        Map<String, Object> tooShort = changePassword(token, "Test@123", "Ab1@");
        assertEquals(40001, code(tooShort), "长度不足必须 40001：" + tooShort);
        assertTrue(String.valueOf(tooShort.get("msg")).contains("8-32"),
                "msg 必须说明长度规则：" + tooShort.get("msg"));

        Map<String, Object> tooLong = changePassword(token, "Test@123",
                "Ab1@Ab1@Ab1@Ab1@Ab1@Ab1@Ab1@Ab1@Ab1@");
        assertEquals(40001, code(tooLong), "长度超过 32 必须 40001：" + tooLong);
        assertTrue(String.valueOf(tooLong.get("msg")).contains("8-32"),
                "msg 必须说明长度规则：" + tooLong.get("msg"));

        Map<String, Object> onlyLower = changePassword(token, "Test@123", "abcdefgh");
        assertEquals(40001, code(onlyLower), "仅小写字母必须 40001：" + onlyLower);
        String lowerMsg = String.valueOf(onlyLower.get("msg"));
        assertTrue(lowerMsg.contains("大写字母") && lowerMsg.contains("数字") && lowerMsg.contains("特殊字符"),
                "msg 必须指明缺少的字符类别：" + lowerMsg);

        Map<String, Object> twoClasses = changePassword(token, "Test@123", "abcdefg1");
        assertEquals(40001, code(twoClasses), "仅两类字符必须 40001：" + twoClasses);
        String twoMsg = String.valueOf(twoClasses.get("msg"));
        assertTrue(twoMsg.contains("大写字母") && twoMsg.contains("特殊字符"),
                "msg 必须指明缺少的字符类别：" + twoMsg);

        // 三次失败都不改口令
        assertEquals(0, code(loginRaw("wang.fang", "Test@123")), "弱口令被拒后原口令必须仍可登录");
    }

    /** 新口令与原口令相同 → 40001「新口令不能与原口令相同」。 */
    @Test
    @Order(4)
    void sameAsOldPasswordIsRejected() throws Exception {
        String token = login("li.na", "Test@123");
        Map<String, Object> resp = changePassword(token, "Test@123", "Test@123");
        assertEquals(40001, code(resp), "新旧口令相同必须 40001：" + resp);
        assertEquals("新口令不能与原口令相同", resp.get("msg"));
        assertEquals(0, code(loginRaw("li.na", "Test@123")), "改密失败后原口令必须仍可登录");
    }

    /** 未登录 → 40100。 */
    @Test
    @Order(5)
    void unauthenticatedChangePasswordIsRejected() throws Exception {
        Map<String, Object> req = new LinkedHashMap<String, Object>();
        req.put("oldPassword", "Test@123");
        req.put("newPassword", "NewPass@456");
        MvcResult result = mockMvc.perform(post("/api/v1/auth/change-password")
                .contentType(MediaType.APPLICATION_JSON)
                .content(JsonUtils.toJson(req))).andReturn();
        Map<String, Object> resp = JsonUtils.parseMap(result.getResponse().getContentAsString());
        assertEquals(40100, code(resp), "未登录改密必须 40100：" + resp);
    }

    // ==================== 测试辅助 ====================

    private Map<String, Object> changePassword(String token, String oldPassword, String newPassword)
            throws Exception {
        Map<String, Object> req = new LinkedHashMap<String, Object>();
        req.put("oldPassword", oldPassword);
        req.put("newPassword", newPassword);
        MvcResult result = mockMvc.perform(post("/api/v1/auth/change-password")
                .header("Authorization", token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(JsonUtils.toJson(req))).andReturn();
        return JsonUtils.parseMap(result.getResponse().getContentAsString());
    }

    private String login(String username, String password) throws Exception {
        Map<String, Object> resp = loginRaw(username, password);
        assertEquals(0, code(resp), "登录应成功：" + resp);
        return "Bearer " + String.valueOf(data(resp).get("token"));
    }

    private Map<String, Object> loginRaw(String username, String password) throws Exception {
        Map<String, Object> req = new LinkedHashMap<String, Object>();
        req.put("username", username);
        req.put("password", password);
        MvcResult result = mockMvc.perform(post("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content(JsonUtils.toJson(req))).andReturn();
        return JsonUtils.parseMap(result.getResponse().getContentAsString());
    }

    private int code(Map<String, Object> resp) {
        return ((Number) resp.get("code")).intValue();
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> data(Map<String, Object> resp) {
        return (Map<String, Object>) resp.get("data");
    }
}
