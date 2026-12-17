package com.ac.system;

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

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/**
 * 侧边栏路由（GET /api/v1/menus/routers）与种子数据契约测试。
 *
 * <p>场景：真实 Spring 上下文 + 真实 H2 内存库（data.sql 全新装载）+ 真实鉴权拦截器。</p>
 * 1) 种子齐全：sys_menu 44 条、sys_role_menu 78 条；ADMIN 持有 31-44，FLOW_ADMIN 持有 31-37、40 与 43，
 *    EMPLOYEE 持有 31-34、40 与 43（演示数据里没有 FLOW_ADMIN 用户，角色授权直接按角色校验）；
 * 2) ADMIN 的 routers：工作台下 8 个（待办/我发起的/已办/发起审批/抄送我的/我的委托/消息中心/我的草稿），
 *    管理下 12 个（按 sortNo：模板管理/用户管理/表单管理/部门管理/统计报表/开放应用/角色管理/菜单管理/字典管理/回调日志/操作日志/审批查询）；
 * 3) EMPLOYEE（wang.fang）：只有工作台 8 个（含我的草稿），不含任何管理菜单；
 * 4) FLOW_ADMIN：临时给 zhang.lei 绑定 role 2 后，得到工作台 8 个 + 管理下 模板管理/表单管理/部门管理/统计报表，
 *    不含 用户管理/角色管理/菜单管理/字典管理/开放应用；验证后删除临时绑定；
 * 5) visible=0 与 status=0 的菜单不返回；改回 1 后恢复。
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:ac_menu_router_test;MODE=MySQL;DATABASE_TO_UPPER=FALSE;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver"
})
@AutoConfigureMockMvc
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class MenuRouterApiTest {

    private static final long ADMIN = 1001L;
    private static final long ZHANG_LEI = 1002L;
    private static final long WANG_FANG = 1004L;

    private static final List<String> WORKBENCH = Arrays.asList("2", "3", "31", "32", "33", "34", "40", "43");
    // 按 sortNo：模板1/用户2/表单3/部门4/统计5/开放6/角色8/菜单9/字典10/回调日志11/操作日志12/审批查询13
    private static final List<String> ADMIN_MANAGE = Arrays.asList("5", "6", "35", "36", "37", "38", "25", "26", "27", "41", "42", "44");
    private static final List<String> FLOW_ADMIN_MANAGE = Arrays.asList("5", "35", "36", "37");

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private TokenService tokenService;

    @Autowired
    private DataSource dataSource;

    /** 种子：菜单 44 条、角色菜单 78 条，新增 31-44 的角色授权按约定分配。 */
    @Test
    @Order(1)
    void seedMenuAndRoleMenuCountsAreComplete() throws Exception {
        assertEquals(44L, count("SELECT COUNT(*) FROM sys_menu WHERE deleted = 0"), "全新库 sys_menu 应为 44 条");
        assertEquals(78L, count("SELECT COUNT(*) FROM sys_role_menu WHERE deleted = 0"), "全新库 sys_role_menu 应为 78 条");
        assertEquals(Arrays.asList(31L, 32L, 33L, 34L, 35L, 36L, 37L, 38L, 39L, 40L, 41L, 42L, 43L, 44L),
                roleMenuIds(1L), "ADMIN 应持有新增菜单 31-44（含我的草稿 43 与审批查询 44）");
        assertEquals(Arrays.asList(31L, 32L, 33L, 34L, 35L, 36L, 37L, 40L, 43L),
                roleMenuIds(2L), "FLOW_ADMIN 应持有 31-37、40 消息中心与 43 我的草稿（不含 38 开放应用与 44 审批查询）");
        assertEquals(Arrays.asList(31L, 32L, 33L, 34L, 40L, 43L),
                roleMenuIds(3L), "EMPLOYEE 应持有 31-34、40 消息中心与 43 我的草稿");
        assertEquals(Arrays.asList(5050L, 5051L, 5052L, 5053L, 5054L, 5055L, 5056L, 5057L, 5058L,
                        5059L, 5060L, 5061L, 5062L, 5063L, 5064L, 5065L, 5066L, 5067L, 5068L, 5069L,
                        5070L, 5071L, 5072L, 5073L, 5074L, 5075L, 5076L, 5077L, 5078L),
                roleMenuRowIds(), "新增关联 id 应为 5050-5078");
    }

    /** ADMIN：工作台 8 个、管理 12 个，均按 sortNo 排序。 */
    @Test
    @Order(2)
    void adminRoutersContainAllSidebarMenus() throws Exception {
        Map<String, Object> body = getJson("/api/v1/menus/routers", ADMIN, "admin");
        assertEquals(0, code(body), "admin 读 routers 应成功：" + body);
        List<Map<String, Object>> roots = list(body.get("data"));
        assertEquals(2, roots.size(), "ADMIN 根菜单应为 工作台/管理 两个：" + names(roots));
        assertEquals("工作台", roots.get(0).get("menuName"));
        assertEquals(WORKBENCH, childIds(roots.get(0)), "工作台下应按 sortNo 返回 8 个页面菜单");
        assertEquals("管理", roots.get(1).get("menuName"));
        assertEquals(ADMIN_MANAGE, childIds(roots.get(1)), "管理下应按 sortNo 返回 12 个页面菜单");
    }

    /** EMPLOYEE（wang.fang）：只有工作台 8 个（含我的草稿），不含任何管理菜单。 */
    @Test
    @Order(3)
    void employeeRoutersOnlyShowWorkbench() throws Exception {
        Map<String, Object> body = getJson("/api/v1/menus/routers", WANG_FANG, "wang.fang");
        assertEquals(0, code(body), "wang.fang 读 routers 应成功：" + body);
        List<Map<String, Object>> roots = list(body.get("data"));
        assertEquals(1, roots.size(), "EMPLOYEE 根菜单只应有工作台：" + names(roots));
        assertEquals("工作台", roots.get(0).get("menuName"));
        assertEquals(WORKBENCH, childIds(roots.get(0)), "EMPLOYEE 应看到工作台 8 个页面菜单");
    }

    /** FLOW_ADMIN：临时绑定 role 2，验证路由为 工作台 8 个 + 管理下 模板/表单/部门/统计报表。 */
    @Test
    @Order(4)
    void flowAdminRoutersShowWorkbenchAndAuthorizedManageMenus() throws Exception {
        // 演示数据里 5 个用户都不是 FLOW_ADMIN，这里临时给 zhang.lei 绑定 role 2，断言后删除
        execute("INSERT INTO sys_user_role (id, user_id, role_id, created_by, updated_by) VALUES (900001, 1002, 2, 1001, 1001)");
        try {
            Map<String, Object> body = getJson("/api/v1/menus/routers", ZHANG_LEI, "zhang.lei");
            assertEquals(0, code(body), "FLOW_ADMIN 读 routers 应成功：" + body);
            List<Map<String, Object>> roots = list(body.get("data"));
            assertEquals(2, roots.size(), "FLOW_ADMIN 根菜单应为 工作台/管理 两个：" + names(roots));
            assertEquals("工作台", roots.get(0).get("menuName"));
            assertEquals(WORKBENCH, childIds(roots.get(0)), "FLOW_ADMIN 应看到工作台 8 个页面菜单");
            assertEquals("管理", roots.get(1).get("menuName"));
            assertEquals(FLOW_ADMIN_MANAGE, childIds(roots.get(1)),
                    "FLOW_ADMIN 管理下应只有 模板管理/表单管理/部门管理/统计报表");
        } finally {
            execute("DELETE FROM sys_user_role WHERE id = 900001");
        }
    }

    /** visible=0 与 status=0 的菜单不出现在 routers，改回 1 后恢复。 */
    @Test
    @Order(5)
    void routersHideInvisibleAndDisabledMenus() throws Exception {
        try {
            assertEquals(0, code(updateMenu37(0, null)), "把统计报表 visible 改为 0 应成功");
            List<String> hidden = childIds(node(getJson("/api/v1/menus/routers", ADMIN, "admin"), "管理"));
            assertEquals(Arrays.asList("5", "6", "35", "36", "38", "25", "26", "27", "41", "42", "44"), hidden,
                    "visible=0 的统计报表不得出现在 routers");

            assertEquals(0, code(updateMenu37(1, null)), "把统计报表 visible 改回 1 应成功");
            List<String> restored = childIds(node(getJson("/api/v1/menus/routers", ADMIN, "admin"), "管理"));
            assertEquals(ADMIN_MANAGE, restored, "visible 改回 1 后统计报表应恢复");

            assertEquals(0, code(updateMenu37(null, 0)), "把统计报表 status 改为 0 应成功");
            List<String> disabled = childIds(node(getJson("/api/v1/menus/routers", ADMIN, "admin"), "管理"));
            assertEquals(Arrays.asList("5", "6", "35", "36", "38", "25", "26", "27", "41", "42", "44"), disabled,
                    "status=0 的统计报表不得出现在 routers");

            assertEquals(0, code(updateMenu37(null, 1)), "把统计报表 status 改回 1 应成功");
            List<String> enabled = childIds(node(getJson("/api/v1/menus/routers", ADMIN, "admin"), "管理"));
            assertEquals(ADMIN_MANAGE, enabled, "status 改回 1 后统计报表应恢复");
        } finally {
            // 即便断言失败也把种子菜单恢复原状（本类用独立内存库，不影响其他用例）
            updateMenu37(1, 1);
        }
    }

    // ==================== 辅助 ====================

    private Map<String, Object> updateMenu37(Integer visible, Integer status) throws Exception {
        StringBuilder json = new StringBuilder("{");
        if (visible != null) {
            json.append("\"visible\":").append(visible);
        }
        if (status != null) {
            if (json.length() > 1) {
                json.append(",");
            }
            json.append("\"status\":").append(status);
        }
        json.append("}");
        MvcResult result = mockMvc.perform(put("/api/v1/menus/37")
                .header("Authorization", token(ADMIN, "admin"))
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.toString())).andReturn();
        return JsonUtils.parseMap(result.getResponse().getContentAsString());
    }

    private Map<String, Object> getJson(String path, long userId, String username) throws Exception {
        MvcResult result = mockMvc.perform(get(path)
                .header("Authorization", token(userId, username))).andReturn();
        return JsonUtils.parseMap(result.getResponse().getContentAsString());
    }

    private String token(long userId, String username) {
        return "Bearer " + tokenService.issue(Long.valueOf(userId), username);
    }

    private int code(Map<String, Object> body) {
        return ((Number) body.get("code")).intValue();
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> list(Object value) {
        return (List<Map<String, Object>>) value;
    }

    private Map<String, Object> node(Map<String, Object> body, String menuName) {
        assertEquals(0, code(body), "routers 应成功：" + body);
        for (Map<String, Object> root : list(body.get("data"))) {
            if (menuName.equals(root.get("menuName"))) {
                return root;
            }
        }
        throw new AssertionError("routers 中找不到根菜单：" + menuName);
    }

    private List<String> childIds(Map<String, Object> node) {
        List<String> ids = new ArrayList<String>();
        Object children = node == null ? null : node.get("children");
        if (children != null) {
            for (Map<String, Object> child : list(children)) {
                ids.add(String.valueOf(child.get("id")));
            }
        }
        return ids;
    }

    private List<String> names(List<Map<String, Object>> roots) {
        List<String> names = new ArrayList<String>();
        for (Map<String, Object> root : roots) {
            names.add(String.valueOf(root.get("menuName")));
        }
        return names;
    }

    private long count(String sql) throws Exception {
        try (Connection connection = dataSource.getConnection();
             Statement statement = connection.createStatement();
             ResultSet resultSet = statement.executeQuery(sql)) {
            resultSet.next();
            return resultSet.getLong(1);
        }
    }

    private void execute(String sql) throws Exception {
        try (Connection connection = dataSource.getConnection();
             Statement statement = connection.createStatement()) {
            statement.executeUpdate(sql);
        }
    }

    private List<Long> roleMenuIds(long roleId) throws Exception {
        List<Long> ids = new ArrayList<Long>();
        try (Connection connection = dataSource.getConnection();
             Statement statement = connection.createStatement();
             ResultSet resultSet = statement.executeQuery(
                     "SELECT menu_id FROM sys_role_menu WHERE role_id = " + roleId
                             + " AND deleted = 0 AND menu_id BETWEEN 31 AND 44 ORDER BY menu_id")) {
            while (resultSet.next()) {
                ids.add(resultSet.getLong(1));
            }
        }
        assertNotNull(ids);
        return ids;
    }

    private List<Long> roleMenuRowIds() throws Exception {
        List<Long> ids = new ArrayList<Long>();
        try (Connection connection = dataSource.getConnection();
             Statement statement = connection.createStatement();
             ResultSet resultSet = statement.executeQuery(
                     "SELECT id FROM sys_role_menu WHERE id BETWEEN 5050 AND 5078 ORDER BY id")) {
            while (resultSet.next()) {
                ids.add(resultSet.getLong(1));
            }
        }
        return ids;
    }
}
