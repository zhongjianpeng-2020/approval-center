package com.ac.system;

import com.ac.common.security.TokenService;
import com.ac.common.util.JsonUtils;
import com.ac.system.entity.SysRole;
import com.ac.system.mapper.SysRoleMapper;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/**
 * 角色选择接口（GET /api/v1/roles/options）契约测试。
 *
 * <p>回归点：流程设计器把审批人规则选成「指定角色（ROLE）」时，规则值要填角色编码（如 EMPLOYEE），
 * 但下拉原先复用 GET /api/v1/roles，该方法带 @RequirePerm("system:role:list")，流程管理员 / 普通员工
 * 没有该权限 → 40300，角色只能手工输入编码；且列表项含 dataScope / status 等管理字段。
 * 本用例钉住以下语义：</p>
 * 1) 普通员工（wang.fang，EMPLOYEE 角色）调 /roles/options 返回 code=0（只要求登录）；
 * 2) 同一账号调 /api/v1/roles 仍 40300（管理接口权限未被放宽）；
 * 3) 未登录调 /roles/options 返回 40100；
 * 4) 只返回 status=1 且未被逻辑删除的角色，按 id 升序，字段 id / roleCode / roleName。
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:ac_role_option_test;MODE=MySQL;DATABASE_TO_UPPER=FALSE;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver"
})
@AutoConfigureMockMvc
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class RoleOptionApiTest {

    private static final long WANG_FANG = 1004L;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private TokenService tokenService;

    @Autowired
    private SysRoleMapper sysRoleMapper;

    /** 普通员工无 system:role:list，但 /roles/options 只要求登录：code=0，返回演示库 3 个启用角色。 */
    @Test
    @Order(1)
    void employeeCanReadRoleOptionsWithoutRoleListPerm() throws Exception {
        MockHttpServletResponse response = mockMvc.perform(get("/api/v1/roles/options")
                .header("Authorization", token(WANG_FANG, "wang.fang"))).andReturn().getResponse();
        assertEquals(200, response.getStatus(), "只要求登录，HTTP 必须 200");
        Map<String, Object> body = JsonUtils.parseMap(response.getContentAsString());
        assertEquals(0, code(body), "普通员工读角色选项必须成功：" + body);
        List<Map<String, Object>> list = list(body);
        assertEquals(3, list.size(), "演示库启用角色共 3 个：" + list);
        // 按 id 升序：1 ADMIN、2 FLOW_ADMIN、3 EMPLOYEE
        Map<String, Object> admin = list.get(0);
        assertEquals("1", String.valueOf(admin.get("id")), "id 必须序列化为字符串");
        assertEquals("ADMIN", admin.get("roleCode"), "roleCode 是流程规则值要填的编码");
        assertEquals("超级管理员", admin.get("roleName"));
        assertEquals("2", String.valueOf(list.get(1).get("id")));
        assertEquals("FLOW_ADMIN", list.get(1).get("roleCode"));
        assertEquals("流程管理员", list.get(1).get("roleName"));
        assertEquals("3", String.valueOf(list.get(2).get("id")));
        assertEquals("EMPLOYEE", list.get(2).get("roleCode"));
        assertEquals("普通员工", list.get(2).get("roleName"), "EMPLOYEE 角色必须可选（设计器默认编码）");
        assertTrue(admin.get("id") instanceof String, "id 必须是字符串（雪花 id）");
        assertTrue(admin.containsKey("roleCode") && admin.containsKey("roleName"), "下拉必需字段必须存在");
        assertTrue(!admin.containsKey("dataScope") && !admin.containsKey("status"),
                "选项接口不得暴露 dataScope / status 等管理字段：" + admin);
    }

    /** 同一普通员工调管理接口 /api/v1/roles 仍 40300（权限没有被顺手放宽）。 */
    @Test
    @Order(2)
    void employeeStillGets40300OnRoleList() throws Exception {
        MockHttpServletResponse response = mockMvc.perform(get("/api/v1/roles")
                .header("Authorization", token(WANG_FANG, "wang.fang"))).andReturn().getResponse();
        Map<String, Object> body = JsonUtils.parseMap(response.getContentAsString());
        assertEquals(40300, code(body), "角色管理接口必须仍拒绝普通员工：" + body);
    }

    /** 未登录：40100（统一 HTTP 200 + 业务错误码）。 */
    @Test
    @Order(3)
    void anonymousGets40100() throws Exception {
        MockHttpServletResponse response = mockMvc.perform(get("/api/v1/roles/options")).andReturn().getResponse();
        assertEquals(200, response.getStatus(), "鉴权错误统一走 HTTP 200 + body.code");
        Map<String, Object> body = JsonUtils.parseMap(response.getContentAsString());
        assertEquals(40100, code(body), "未登录必须 40100：" + body);
    }

    /** 停用（status=0）与已逻辑删除的角色不得出现在选项里。 */
    @Test
    @Order(4)
    void optionsExcludeDisabledAndLogicallyDeletedRoles() throws Exception {
        insertRole("opt.off", "停用角色", Integer.valueOf(0));
        assertEquals(3, optionsCount(WANG_FANG), "status=0 的角色不得返回");

        Long deletedId = insertRole("opt.del", "已删角色", Integer.valueOf(1));
        sysRoleMapper.deleteById(deletedId);
        assertNull(sysRoleMapper.selectById(deletedId), "逻辑删除后常规查询不可见");
        assertEquals(3, optionsCount(WANG_FANG), "已逻辑删除的角色不得返回");
    }

    // ==================== 测试辅助 ====================

    private int optionsCount(long userId) throws Exception {
        return options(userId).size();
    }

    private List<Map<String, Object>> options(long userId) throws Exception {
        MockHttpServletResponse response = mockMvc.perform(get("/api/v1/roles/options")
                .header("Authorization", token(userId, "wang.fang"))).andReturn().getResponse();
        Map<String, Object> body = JsonUtils.parseMap(response.getContentAsString());
        assertEquals(0, code(body), "角色选项接口应成功：" + body);
        return list(body);
    }

    private Long insertRole(String roleCode, String roleName, Integer status) {
        SysRole role = new SysRole();
        role.setRoleCode(roleCode);
        role.setRoleName(roleName);
        role.setDataScope(Integer.valueOf(1));
        role.setSortNo(Integer.valueOf(99));
        role.setStatus(status);
        sysRoleMapper.insert(role);
        assertNotNull(role.getId(), "插入后必须回填 id");
        return role.getId();
    }

    private String token(long userId, String username) {
        return "Bearer " + tokenService.issue(Long.valueOf(userId), username);
    }

    private int code(Map<String, Object> body) {
        return ((Number) body.get("code")).intValue();
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> list(Map<String, Object> body) {
        return (List<Map<String, Object>>) body.get("data");
    }
}
