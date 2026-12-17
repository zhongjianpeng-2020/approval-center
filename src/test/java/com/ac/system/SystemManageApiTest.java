package com.ac.system;

import com.ac.common.security.TokenService;
import com.ac.common.util.JsonUtils;
import com.ac.system.entity.SysRoleMenu;
import com.ac.system.entity.SysUserRole;
import com.ac.system.mapper.SysRoleMenuMapper;
import com.ac.system.mapper.SysUserRoleMapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/**
 * 系统管理三域（角色 / 菜单 / 字典）增删改查契约测试。
 *
 * <p>回归点：RoleController / MenuController / DictController 原先只有查询接口，全部没有增删改，
 * 系统管理页面无法维护角色、菜单与字典。本用例走真实 Spring 上下文 + H2 + 鉴权拦截器，
 * 钉住以下契约：</p>
 * 角色：新增（带 menuIds）→ 列表字段补齐（sortNo/remark/createdTime）→ 详情 menuIds →
 *       修改（不传 menuIds 不动菜单）→ 重分配菜单（清空再复活，验证唯一键不含 deleted）→
 *       编码重复 40900（含已逻辑删除行）→ 删除内置角色 40900 → 删除有用户的角色 40900 → 删除成功；
 * 菜单：新增（字段与树回显）→ 必填校验 40001 → 删除有子菜单 40900 → 挂到自身/子孙 40001 →
 *       删除时清理 sys_role_menu；
 * 字典：新增 → 重复 40900（含已逻辑删除行）→ 按类型查询含新增项（默认仍只返回启用项）→
 *       类型汇总 → 修改（dictType/dictCode 不可改）→ 删除；
 * 权限：普通员工调用写接口 40300；/roles/options 与 GET /dicts/{type} 仍只要求登录。
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:ac_system_manage_test;MODE=MySQL;DATABASE_TO_UPPER=FALSE;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver"
})
@AutoConfigureMockMvc
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class SystemManageApiTest {

    private static final long ADMIN = 1001L;
    private static final long ZHANG_LEI = 1002L;
    private static final long WANG_FANG = 1004L;

    private static String createdRoleId;
    private static String createdMenuId;
    private static String createdChildMenuId;
    private static String createdDictId;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private TokenService tokenService;

    @Autowired
    private SysRoleMenuMapper sysRoleMenuMapper;

    @Autowired
    private SysUserRoleMapper sysUserRoleMapper;

    // ==================== 角色 ====================

    /** 新增角色（带 menuIds）：返回 data.id 字符串；列表字段补齐；详情 menuIds 正确。 */
    @Test
    @Order(1)
    void roleCreateAndDetail() throws Exception {
        Map<String, Object> req = roleBody("APPROVER", "审批专员", 2, 9, 1, "验收角色");
        req.put("menuIds", Arrays.asList("2", "3"));
        Map<String, Object> resp = call(post("/api/v1/roles"), req, ADMIN);
        assertEquals(0, code(resp), "新增角色应成功：" + resp);
        Object id = data(resp).get("id");
        assertTrue(id instanceof String, "id 必须序列化为字符串：" + id);
        createdRoleId = String.valueOf(id);

        Map<String, Object> vo = findRole(roleList(ADMIN), "APPROVER");
        assertNotNull(vo, "列表必须能看到新建角色：" + roleList(ADMIN));
        assertTrue(vo.get("id") instanceof String, "列表 id 必须是字符串");
        assertEquals(createdRoleId, String.valueOf(vo.get("id")));
        assertEquals("审批专员", vo.get("roleName"));
        assertEquals(2, ((Number) vo.get("dataScope")).intValue());
        assertEquals(9, ((Number) vo.get("sortNo")).intValue(), "列表必须补齐 sortNo");
        assertEquals(1, ((Number) vo.get("status")).intValue());
        assertEquals("验收角色", vo.get("remark"), "列表必须补齐 remark");
        assertNotNull(vo.get("createdTime"), "列表必须补齐 createdTime");

        Map<String, Object> detail = call(get("/api/v1/roles/" + createdRoleId), null, ADMIN);
        assertEquals(0, code(detail), "角色详情应成功：" + detail);
        Map<String, Object> detailData = data(detail);
        assertEquals("APPROVER", detailData.get("roleCode"));
        assertEquals(Arrays.asList("2", "3"), detailData.get("menuIds"), "详情 menuIds 必须是字符串数组且与新增时一致：" + detailData);
    }

    /** 角色编码重复（已存在 ADMIN）：40900。 */
    @Test
    @Order(2)
    void roleCreateDuplicateCodeReturns40900() throws Exception {
        Map<String, Object> resp = call(post("/api/v1/roles"),
                roleBody("ADMIN", "重复编码", 1, 0, 1, null), ADMIN);
        assertEquals(40900, code(resp), "角色编码重复必须 40900：" + resp);
        assertTrue(msg(resp).contains("角色编码已存在"), "msg 必须说明原因：" + resp);
    }

    /** 新增参数校验：dataScope 只能 1..5、status 只能 0/1、roleName 必填 → 40001。 */
    @Test
    @Order(3)
    void roleCreateValidationReturns40001() throws Exception {
        Map<String, Object> scope = call(post("/api/v1/roles"),
                roleBody("BAD_SCOPE", "非法数据范围", 6, 0, 1, null), ADMIN);
        assertEquals(40001, code(scope), "dataScope=6 必须 40001：" + scope);
        assertTrue(msg(scope).contains("dataScope"), "msg 必须说明 dataScope：" + scope);

        Map<String, Object> status = call(post("/api/v1/roles"),
                roleBody("BAD_STATUS", "非法状态", 1, 0, 2, null), ADMIN);
        assertEquals(40001, code(status), "status=2 必须 40001：" + status);

        Map<String, Object> blankName = call(post("/api/v1/roles"),
                roleBody("BLANK_NAME", "  ", 1, 0, 1, null), ADMIN);
        assertEquals(40001, code(blankName), "roleName 空白必须 40001：" + blankName);

        Map<String, Object> missingCode = call(post("/api/v1/roles"),
                roleBody(null, "缺编码", 1, 0, 1, null), ADMIN);
        assertEquals(40001, code(missingCode), "roleCode 缺失必须 40001：" + missingCode);
    }

    /** 修改角色（不传 menuIds）：字段更新成功，menuIds 保持原样；remark 传空串表示清空。 */
    @Test
    @Order(4)
    void roleUpdateWithoutMenuIdsKeepsMenus() throws Exception {
        Map<String, Object> req = roleBody(null, "审批专员（改）", 3, null, null, "");
        Map<String, Object> resp = call(put("/api/v1/roles/" + createdRoleId), req, ADMIN);
        assertEquals(0, code(resp), "修改角色应成功：" + resp);
        assertNull(resp.get("data"), "修改接口 data 必须为 null：" + resp);

        Map<String, Object> detailData = data(call(get("/api/v1/roles/" + createdRoleId), null, ADMIN));
        assertEquals("APPROVER", detailData.get("roleCode"), "roleCode 不传 = 不改");
        assertEquals("审批专员（改）", detailData.get("roleName"));
        assertEquals(3, ((Number) detailData.get("dataScope")).intValue());
        assertEquals(9, ((Number) detailData.get("sortNo")).intValue(), "sortNo 不传 = 不改");
        assertEquals(1, ((Number) detailData.get("status")).intValue(), "status 不传 = 不改");
        assertNull(detailData.get("remark"), "remark 传空串应清空为 null");
        assertEquals(Arrays.asList("2", "3"), detailData.get("menuIds"), "不传 menuIds 不得改动菜单权限");
    }

    /** 重分配菜单：清空 → 再分配（复活旧行）→ 通过 PUT /roles/{id} 的 menuIds 覆盖。 */
    @Test
    @Order(5)
    void roleReassignMenusHandlesLogicalDeletedRows() throws Exception {
        Map<String, Object> clear = new LinkedHashMap<String, Object>();
        clear.put("menuIds", new ArrayList<String>());
        Map<String, Object> clearResp = call(put("/api/v1/roles/" + createdRoleId + "/menus"), clear, ADMIN);
        assertEquals(0, code(clearResp), "清空角色菜单应成功：" + clearResp);
        assertEquals(new ArrayList<String>(), menuIdsOf(createdRoleId), "清空后 menuIds 必须是 []");

        // 再次分配之前已逻辑删除的 (role, 2)/(role, 3)：唯一键不含 deleted，必须复活旧行而不是 INSERT
        Map<String, Object> revive = new LinkedHashMap<String, Object>();
        revive.put("menuIds", Arrays.asList("2", "3", "2"));
        Map<String, Object> reviveResp = call(put("/api/v1/roles/" + createdRoleId + "/menus"), revive, ADMIN);
        assertEquals(0, code(reviveResp), "重新分配已删除过的菜单关联必须成功（复活旧行，不撞唯一键）：" + reviveResp);
        assertEquals(Arrays.asList("2", "3"), menuIdsOf(createdRoleId), "menuIds 应去重并按 id 升序：" + menuIdsOf(createdRoleId));

        // PUT /roles/{id} 传 menuIds：覆盖菜单权限
        Map<String, Object> update = new LinkedHashMap<String, Object>();
        update.put("menuIds", Arrays.asList("4", "5"));
        Map<String, Object> updateResp = call(put("/api/v1/roles/" + createdRoleId), update, ADMIN);
        assertEquals(0, code(updateResp), "修改角色并传 menuIds 应成功：" + updateResp);
        assertEquals(Arrays.asList("4", "5"), menuIdsOf(createdRoleId), "menuIds 应被覆盖为 [4,5]");

        // 不存在的菜单 → 40001，且不破坏已有权限
        Map<String, Object> bad = new LinkedHashMap<String, Object>();
        bad.put("menuIds", Arrays.asList("4", "999999"));
        Map<String, Object> badResp = call(put("/api/v1/roles/" + createdRoleId + "/menus"), bad, ADMIN);
        assertEquals(40001, code(badResp), "分配不存在的菜单必须 40001：" + badResp);
        assertEquals(Arrays.asList("4", "5"), menuIdsOf(createdRoleId), "失败的分配不得改动原权限");
    }

    /** 删除内置角色：ADMIN / FLOW_ADMIN / EMPLOYEE 均 40900 且说明「内置角色不能删除」。 */
    @Test
    @Order(6)
    void roleDeleteBuiltinReturns40900() throws Exception {
        for (long roleId : new long[]{1L, 2L, 3L}) {
            Map<String, Object> resp = call(delete("/api/v1/roles/" + roleId), null, ADMIN);
            assertEquals(40900, code(resp), "内置角色 " + roleId + " 禁止删除：" + resp);
            assertTrue(msg(resp).contains("内置角色不能删除"), "msg 必须说明内置角色不能删除：" + resp);
        }
    }

    /** 删除仍有用户的非内置角色：40900 并说明人数。 */
    @Test
    @Order(7)
    void roleDeleteWithUsersReturns40900() throws Exception {
        Map<String, Object> created = call(post("/api/v1/roles"),
                roleBody("REVIEWER", "复核人", 4, 5, 1, null), ADMIN);
        assertEquals(0, code(created), "准备数据：新建 REVIEWER 角色应成功：" + created);
        String reviewerId = String.valueOf(data(created).get("id"));
        SysUserRole relation = new SysUserRole();
        relation.setUserId(Long.valueOf(ZHANG_LEI));
        relation.setRoleId(Long.valueOf(reviewerId));
        sysUserRoleMapper.insert(relation);

        Map<String, Object> resp = call(delete("/api/v1/roles/" + reviewerId), null, ADMIN);
        assertEquals(40900, code(resp), "角色下仍有用户必须拒绝删除：" + resp);
        assertTrue(msg(resp).contains("1 名用户"), "msg 必须说明人数：" + resp);
    }

    /** 删除成功（逻辑删除）：列表不可见、详情 40400；被已逻辑删除行占用的编码再次新增 → 40900 且明确说明。 */
    @Test
    @Order(8)
    void roleDeleteSuccessAndDeletedCodeStillOccupied() throws Exception {
        Map<String, Object> resp = call(delete("/api/v1/roles/" + createdRoleId), null, ADMIN);
        assertEquals(0, code(resp), "无用户的非内置角色应可删除：" + resp);
        assertNull(resp.get("data"), "删除接口 data 必须为 null：" + resp);

        assertNull(findRole(roleList(ADMIN), "APPROVER"), "逻辑删除后列表不得再出现该角色");
        assertEquals(40400, code(call(get("/api/v1/roles/" + createdRoleId), null, ADMIN)), "删除后详情 40400");

        Map<String, Object> reuse = call(post("/api/v1/roles"),
                roleBody("APPROVER", "复用编码", 2, 9, 1, null), ADMIN);
        assertEquals(40900, code(reuse), "已逻辑删除角色占用的编码再次新增必须 40900：" + reuse);
        assertTrue(msg(reuse).contains("已逻辑删除"), "msg 必须明确说明被已逻辑删除记录占用：" + reuse);
    }

    /** 权限：普通员工没有 system:role:* / system:menu:edit / system:dict:edit，写接口 40300；登录即可的接口保持可用。 */
    @Test
    @Order(9)
    void employeeIsForbiddenOnManageApisButCanReadOptions() throws Exception {
        assertEquals(40300, code(call(post("/api/v1/roles"),
                roleBody("FORBIDDEN_ROLE", "越权角色", 1, 0, 1, null), WANG_FANG)), "员工新增角色必须 40300");
        assertEquals(40300, code(call(get("/api/v1/roles"), null, WANG_FANG)), "员工读角色列表必须仍 40300");
        assertEquals(40300, code(call(get("/api/v1/roles/1"), null, WANG_FANG)), "员工读角色详情必须 40300");
        assertEquals(40300, code(call(put("/api/v1/roles/1/menus"),
                menuBody(Arrays.asList("1")), WANG_FANG)), "员工重分配角色菜单必须 40300");
        assertEquals(40300, code(call(delete("/api/v1/roles/3"), null, WANG_FANG)), "员工删除角色必须 40300");
        assertEquals(40300, code(call(post("/api/v1/menus"),
                menuRequestBody("4", "越权菜单", "C", "/forbidden", null, null, 1, 1, 1), WANG_FANG)), "员工新增菜单必须 40300");
        assertEquals(40300, code(call(delete("/api/v1/menus/2"), null, WANG_FANG)), "员工删除菜单必须 40300");
        assertEquals(40300, code(call(post("/api/v1/dicts"), dictBody("hack", "hack", "越权", 1, null, 1), WANG_FANG)),
                "员工新增字典必须 40300");
        assertEquals(40300, code(call(delete("/api/v1/dicts/1"), null, WANG_FANG)), "员工删除字典必须 40300");
        assertEquals(40300, code(call(get("/api/v1/dicts/types"), null, WANG_FANG)), "员工读字典类型汇总必须 40300");

        // 只要求登录的两个接口保持可用
        assertEquals(0, code(call(get("/api/v1/roles/options"), null, WANG_FANG)), "/roles/options 必须仍只要求登录");
        assertEquals(0, code(call(get("/api/v1/dicts/leave_type"), null, WANG_FANG)), "GET /dicts/{type} 必须仍只要求登录");
    }

    // ==================== 菜单 ====================

    /** 新增菜单（C）：返回 id 字符串；树节点字段补齐（visible/status/children）；父节点下可见。 */
    @Test
    @Order(10)
    void menuCreateAndTree() throws Exception {
        Map<String, Object> resp = call(post("/api/v1/menus"),
                menuRequestBody("4", "测试菜单", "C", "/test-menu", "test:menu:list", "el-icon-test", 11, 1, 1), ADMIN);
        assertEquals(0, code(resp), "新增菜单应成功：" + resp);
        Object id = data(resp).get("id");
        assertTrue(id instanceof String, "菜单 id 必须序列化为字符串：" + id);
        createdMenuId = String.valueOf(id);

        Map<String, Object> node = findNode(menuTree(ADMIN), "测试菜单");
        assertNotNull(node, "菜单树必须能看到新增菜单");
        assertEquals(createdMenuId, String.valueOf(node.get("id")));
        assertEquals("4", String.valueOf(node.get("parentId")), "parentId 必须序列化为字符串");
        assertEquals("C", node.get("menuType"));
        assertEquals("/test-menu", node.get("path"));
        assertEquals("test:menu:list", node.get("perm"));
        assertEquals("el-icon-test", node.get("icon"));
        assertEquals(11, ((Number) node.get("sortNo")).intValue());
        assertEquals(1, ((Number) node.get("visible")).intValue(), "树节点必须补齐 visible");
        assertEquals(1, ((Number) node.get("status")).intValue(), "树节点必须补齐 status");
        assertTrue(node.get("children") instanceof List, "树节点必须带 children 数组");
    }

    /** 菜单新增校验：C 缺 path、F 缺 perm、非法 menuType、父菜单不存在、名称必填 → 40001。 */
    @Test
    @Order(11)
    void menuCreateValidationReturns40001() throws Exception {
        Map<String, Object> noPath = call(post("/api/v1/menus"),
                menuRequestBody("4", "缺路径菜单", "C", null, "x:y", null, 0, 1, 1), ADMIN);
        assertEquals(40001, code(noPath), "C 类型缺 path 必须 40001：" + noPath);
        assertTrue(msg(noPath).contains("path"), "msg 必须说明 path：" + noPath);

        Map<String, Object> noPerm = call(post("/api/v1/menus"),
                menuRequestBody("4", "缺权限按钮", "F", null, null, null, 0, 1, 1), ADMIN);
        assertEquals(40001, code(noPerm), "F 类型缺 perm 必须 40001：" + noPerm);
        assertTrue(msg(noPerm).contains("perm"), "msg 必须说明 perm：" + noPerm);

        Map<String, Object> badType = call(post("/api/v1/menus"),
                menuRequestBody("4", "非法类型", "X", "/x", null, null, 0, 1, 1), ADMIN);
        assertEquals(40001, code(badType), "menuType 只能是 M/C/F：" + badType);

        Map<String, Object> noParent = call(post("/api/v1/menus"),
                menuRequestBody("999999", "孤儿菜单", "M", "/orphan", null, null, 0, 1, 1), ADMIN);
        assertEquals(40001, code(noParent), "父菜单不存在必须 40001：" + noParent);

        Map<String, Object> blankName = call(post("/api/v1/menus"),
                menuRequestBody("4", "  ", "M", "/blank", null, null, 0, 1, 1), ADMIN);
        assertEquals(40001, code(blankName), "菜单名称必填：" + blankName);

        Map<String, Object> badStatus = call(post("/api/v1/menus"),
                menuRequestBody("4", "非法状态", "M", "/bad-status", null, null, 0, 1, 2), ADMIN);
        assertEquals(40001, code(badStatus), "status 只能 0/1：" + badStatus);
    }

    /** 防环：把自己挂到自己 / 自己的子孙下 → 40001；M 类型 path 可选可建；合法改挂成功。 */
    @Test
    @Order(12)
    void menuCycleDetectionAndUpdate() throws Exception {
        Map<String, Object> child = call(post("/api/v1/menus"),
                menuRequestBody(createdMenuId, "测试子菜单", "M", "/test-menu/sub", null, null, 1, 1, 1), ADMIN);
        assertEquals(0, code(child), "在新建菜单下新增 M 类型子菜单（path 可选）应成功：" + child);
        createdChildMenuId = String.valueOf(data(child).get("id"));

        Map<String, Object> self = new LinkedHashMap<String, Object>();
        self.put("parentId", createdMenuId);
        Map<String, Object> selfResp = call(put("/api/v1/menus/" + createdMenuId), self, ADMIN);
        assertEquals(40001, code(selfResp), "不能把自己挂到自己下：" + selfResp);
        assertTrue(msg(selfResp).contains("自己"), "msg 必须说明不能是自己：" + selfResp);

        Map<String, Object> descendant = new LinkedHashMap<String, Object>();
        descendant.put("parentId", createdChildMenuId);
        Map<String, Object> descendantResp = call(put("/api/v1/menus/" + createdMenuId), descendant, ADMIN);
        assertEquals(40001, code(descendantResp), "不能把自己挂到自己的子孙下：" + descendantResp);
        assertTrue(msg(descendantResp).contains("子孙"), "msg 必须说明子孙菜单：" + descendantResp);

        // 祖先层级未被破坏：测试菜单仍是「管理(4)」的子节点
        Map<String, Object> parentNode = findNode(menuTree(ADMIN), "测试菜单");
        assertNotNull(parentNode);
        assertEquals("4", String.valueOf(parentNode.get("parentId")), "成环请求失败后 parentId 不得变化");

        Map<String, Object> rename = new LinkedHashMap<String, Object>();
        rename.put("menuName", "测试菜单（改）");
        rename.put("sortNo", 12);
        Map<String, Object> renameResp = call(put("/api/v1/menus/" + createdMenuId), rename, ADMIN);
        assertEquals(0, code(renameResp), "修改菜单应成功：" + renameResp);
        assertNull(renameResp.get("data"), "修改接口 data 必须为 null");
        Map<String, Object> renamed = findNode(menuTree(ADMIN), "测试菜单（改）");
        assertNotNull(renamed, "改名后树中应出现新名称");
        assertEquals("/test-menu", renamed.get("path"), "path 不传 = 不改");
        assertEquals(12, ((Number) renamed.get("sortNo")).intValue());
    }

    /** 删除有子菜单：40900；先删子菜单后父菜单可删；删除时清理 sys_role_menu 关联。 */
    @Test
    @Order(13)
    void menuDeleteWithChildrenAndRoleMenuCleanup() throws Exception {
        Map<String, Object> withChild = call(delete("/api/v1/menus/" + createdMenuId), null, ADMIN);
        assertEquals(40900, code(withChild), "有子菜单必须拒绝删除：" + withChild);
        assertTrue(msg(withChild).contains("子菜单"), "msg 必须说明子菜单：" + withChild);

        // 建一个专用角色并把 createdMenuId 分配给它，验证删除菜单会逻辑删除角色菜单关联
        Map<String, Object> role = call(post("/api/v1/roles"),
                roleBody("MENU_LINK_ROLE", "菜单关联角色", 4, 20, 1, null), ADMIN);
        assertEquals(0, code(role), "准备数据：新建角色应成功：" + role);
        String roleId = String.valueOf(data(role).get("id"));
        Map<String, Object> assign = call(put("/api/v1/roles/" + roleId + "/menus"),
                menuBody(Arrays.asList(createdMenuId)), ADMIN);
        assertEquals(0, code(assign), "准备数据：给角色分配菜单应成功：" + assign);
        assertTrue(roleMenuRelationExists(roleId, createdMenuId), "准备数据：sys_role_menu 关联应存在");

        // 删除子菜单（叶子）
        Map<String, Object> childDelete = call(delete("/api/v1/menus/" + createdChildMenuId), null, ADMIN);
        assertEquals(0, code(childDelete), "无子菜单的叶子菜单应可删除：" + childDelete);
        assertNull(findNode(menuTree(ADMIN), "测试子菜单"), "删除后树中不得再出现子菜单");

        // 删除父菜单
        Map<String, Object> parentDelete = call(delete("/api/v1/menus/" + createdMenuId), null, ADMIN);
        assertEquals(0, code(parentDelete), "子菜单已删除，父菜单应可删除：" + parentDelete);
        assertNull(parentDelete.get("data"), "删除接口 data 必须为 null");
        assertNull(findNode(menuTree(ADMIN), "测试菜单（改）"), "删除后树中不得再出现测试菜单");

        // 角色菜单关联应被逻辑删除（常规查询不可见，含已删查询可见 deleted=1）
        List<SysRoleMenu> active = sysRoleMenuMapper.selectList(new QueryWrapper<SysRoleMenu>()
                .eq("role_id", Long.valueOf(roleId)).eq("menu_id", Long.valueOf(createdMenuId)));
        assertTrue(active.isEmpty(), "删除菜单后常规查询 sys_role_menu 不应再有有效关联：" + active);
        SysRoleMenu raw = sysRoleMenuMapper.selectPairIncludeDeleted(Long.valueOf(roleId), Long.valueOf(createdMenuId));
        assertNotNull(raw, "删除菜单不应物理删除 sys_role_menu 行");
        assertEquals(1, raw.getDeleted().intValue(), "sys_role_menu 关联必须被逻辑删除");
        assertEquals(new ArrayList<String>(), menuIdsOf(roleId), "角色详情 menuIds 不应再包含已删除菜单");
    }

    /** 删除不存在的菜单 → 40400。 */
    @Test
    @Order(14)
    void menuDeleteUnknownReturns40400() throws Exception {
        assertEquals(40400, code(call(delete("/api/v1/menus/999999"), null, ADMIN)), "删除不存在菜单应 40400");
    }

    // ==================== 字典 ====================

    /** 新增字典项：返回 id 字符串；按类型查询含新增项且字段补齐；类型汇总计数正确。 */
    @Test
    @Order(15)
    void dictCreateAndQueryByType() throws Exception {
        Map<String, Object> resp = call(post("/api/v1/dicts"),
                dictBody("test_dict", "alpha", "甲", 5, "success", 1), ADMIN);
        assertEquals(0, code(resp), "新增字典应成功：" + resp);
        Object id = data(resp).get("id");
        assertTrue(id instanceof String, "字典 id 必须序列化为字符串：" + id);
        createdDictId = String.valueOf(id);

        Map<String, Object> listResp = call(get("/api/v1/dicts/test_dict"), null, ADMIN);
        assertEquals(0, code(listResp), "按类型查询应成功：" + listResp);
        Map<String, Object> item = findDict(list(listResp), "alpha");
        assertNotNull(item, "按类型查询必须包含新增项：" + list(listResp));
        assertTrue(item.get("id") instanceof String, "字典项 id 必须是字符串：" + item);
        assertEquals(createdDictId, String.valueOf(item.get("id")));
        assertEquals("test_dict", item.get("dictType"), "必须补齐 dictType");
        assertEquals("甲", item.get("dictLabel"));
        assertEquals(5, ((Number) item.get("sortNo")).intValue());
        assertEquals("success", item.get("tagType"));
        assertEquals(1, ((Number) item.get("status")).intValue(), "必须补齐 status");

        // 原有 8 条种子的按类型查询不受影响
        Map<String, Object> leaveResp = call(get("/api/v1/dicts/leave_type"), null, ADMIN);
        assertEquals(4, list(leaveResp).size(), "leave_type 原有 4 项必须保持不变：" + list(leaveResp));
        Map<String, Object> leaveItem = list(leaveResp).get(0);
        assertTrue(leaveItem.containsKey("dictCode") && leaveItem.containsKey("dictLabel")
                && leaveItem.containsKey("tagType") && leaveItem.containsKey("sortNo"), "原有字段必须保留：" + leaveItem);

        // 类型汇总 [{dictType, count}]
        Map<String, Object> typesResp = call(get("/api/v1/dicts/types"), null, ADMIN);
        assertEquals(0, code(typesResp), "字典类型汇总应成功：" + typesResp);
        Map<String, Object> testType = findType(list(typesResp), "test_dict");
        assertNotNull(testType, "类型汇总必须包含 test_dict：" + list(typesResp));
        assertEquals(1, ((Number) testType.get("count")).intValue(), "test_dict 计数应为 1");
        Map<String, Object> leaveType = findType(list(typesResp), "leave_type");
        assertNotNull(leaveType);
        assertEquals(4, ((Number) leaveType.get("count")).intValue(), "leave_type 计数应为 4");
    }

    /** 字典重复 (dictType, dictCode) → 40900；必填与状态校验 → 40001。 */
    @Test
    @Order(16)
    void dictCreateDuplicateAndValidation() throws Exception {
        Map<String, Object> duplicate = call(post("/api/v1/dicts"),
                dictBody("test_dict", "alpha", "重复", 1, null, 1), ADMIN);
        assertEquals(40900, code(duplicate), "同类型同编码重复必须 40900：" + duplicate);
        assertTrue(msg(duplicate).contains("字典项已存在"), "msg 必须说明重复：" + duplicate);

        Map<String, Object> seedDuplicate = call(post("/api/v1/dicts"),
                dictBody("leave_type", "annual", "年假重复", 1, null, 1), ADMIN);
        assertEquals(40900, code(seedDuplicate), "种子字典 (leave_type, annual) 重复必须 40900：" + seedDuplicate);

        assertEquals(40001, code(call(post("/api/v1/dicts"),
                dictBody("test_dict", null, "缺编码", 1, null, 1), ADMIN)), "dictCode 必填");
        assertEquals(40001, code(call(post("/api/v1/dicts"),
                dictBody("test_dict", "beta", " ", 1, null, 1), ADMIN)), "dictLabel 必填");
        assertEquals(40001, code(call(post("/api/v1/dicts"),
                dictBody(null, "beta", "缺类型", 1, null, 1), ADMIN)), "dictType 必填");
        assertEquals(40001, code(call(post("/api/v1/dicts"),
                dictBody("test_dict", "beta", "非法状态", 1, null, 2), ADMIN)), "status 只能 0/1");
    }

    /** 修改字典项：dictLabel / sortNo / tagType / status 生效；dictType / dictCode 不可改（忽略）；默认查询只返回启用项。 */
    @Test
    @Order(17)
    void dictUpdateKeepsTypeAndCodeImmutable() throws Exception {
        Map<String, Object> req = new LinkedHashMap<String, Object>();
        req.put("dictType", "other_type");
        req.put("dictCode", "beta");
        req.put("dictLabel", "甲（改）");
        req.put("sortNo", 6);
        req.put("tagType", "");
        req.put("status", 0);
        Map<String, Object> resp = call(put("/api/v1/dicts/" + createdDictId), req, ADMIN);
        assertEquals(0, code(resp), "修改字典应成功：" + resp);
        assertNull(resp.get("data"), "修改接口 data 必须为 null");

        // 停用后默认查询（既有语义：仅启用项）不再返回
        Map<String, Object> enabledResp = call(get("/api/v1/dicts/test_dict"), null, ADMIN);
        assertTrue(list(enabledResp).isEmpty(), "默认查询仍只返回启用项（status=0 不返回）：" + list(enabledResp));

        // all=true 供管理页回显：含停用项，且 dictType / dictCode 未被修改、tagType 被清空
        Map<String, Object> allResp = call(get("/api/v1/dicts/test_dict?all=true"), null, ADMIN);
        Map<String, Object> item = findDict(list(allResp), "alpha");
        assertNotNull(item, "all=true 必须返回停用项：" + list(allResp));
        assertEquals("test_dict", item.get("dictType"), "dictType 不可修改");
        assertEquals("alpha", item.get("dictCode"), "dictCode 不可修改");
        assertEquals("甲（改）", item.get("dictLabel"));
        assertEquals(6, ((Number) item.get("sortNo")).intValue());
        assertNull(item.get("tagType"), "tagType 传空串应清空为 null");
        assertEquals(0, ((Number) item.get("status")).intValue());
        assertTrue(list(call(get("/api/v1/dicts/other_type?all=true"), null, ADMIN)).isEmpty(),
                "请求体里的 dictType 必须被忽略");

        // status=0 显式过滤也能查到
        assertEquals(1, list(call(get("/api/v1/dicts/test_dict?status=0"), null, ADMIN)).size());

        // 重新启用
        Map<String, Object> enable = new LinkedHashMap<String, Object>();
        enable.put("status", 1);
        assertEquals(0, code(call(put("/api/v1/dicts/" + createdDictId), enable, ADMIN)));
        assertEquals(1, list(call(get("/api/v1/dicts/test_dict"), null, ADMIN)).size(), "重新启用后默认查询应可见");
    }

    /** 删除字典项（逻辑删除）：查询与类型汇总均不再包含；但被已删除记录占用的 (type, code) 再次新增 → 40900 且明确说明。 */
    @Test
    @Order(18)
    void dictDeleteAndDeletedRecordStillOccupiesUniqueKey() throws Exception {
        Map<String, Object> resp = call(delete("/api/v1/dicts/" + createdDictId), null, ADMIN);
        assertEquals(0, code(resp), "删除字典应成功：" + resp);
        assertNull(resp.get("data"), "删除接口 data 必须为 null");

        assertTrue(list(call(get("/api/v1/dicts/test_dict?all=true"), null, ADMIN)).isEmpty(), "删除后按类型查询不得再返回");
        assertNull(findType(list(call(get("/api/v1/dicts/types"), null, ADMIN)), "test_dict"), "删除后类型汇总不得再包含 test_dict");

        Map<String, Object> reuse = call(post("/api/v1/dicts"),
                dictBody("test_dict", "alpha", "复用", 1, null, 1), ADMIN);
        assertEquals(40900, code(reuse), "被已逻辑删除字典占用的 (type, code) 再新增必须 40900：" + reuse);
        assertTrue(msg(reuse).contains("已逻辑删除"), "msg 必须明确说明被已逻辑删除记录占用：" + reuse);
    }

    // ==================== 测试辅助 ====================

    private Map<String, Object> roleBody(String roleCode, String roleName, Integer dataScope,
                                         Integer sortNo, Integer status, String remark) {
        Map<String, Object> body = new LinkedHashMap<String, Object>();
        if (roleCode != null) {
            body.put("roleCode", roleCode);
        }
        if (roleName != null) {
            body.put("roleName", roleName);
        }
        if (dataScope != null) {
            body.put("dataScope", dataScope);
        }
        if (sortNo != null) {
            body.put("sortNo", sortNo);
        }
        if (status != null) {
            body.put("status", status);
        }
        if (remark != null) {
            body.put("remark", remark);
        }
        return body;
    }

    private Map<String, Object> menuBody(List<String> menuIds) {
        Map<String, Object> body = new LinkedHashMap<String, Object>();
        body.put("menuIds", menuIds);
        return body;
    }

    private Map<String, Object> menuRequestBody(String parentId, String menuName, String menuType, String path,
                                                String perm, String icon, Integer sortNo, Integer visible,
                                                Integer status) {
        Map<String, Object> body = new LinkedHashMap<String, Object>();
        if (parentId != null) {
            body.put("parentId", parentId);
        }
        if (menuName != null) {
            body.put("menuName", menuName);
        }
        if (menuType != null) {
            body.put("menuType", menuType);
        }
        if (path != null) {
            body.put("path", path);
        }
        if (perm != null) {
            body.put("perm", perm);
        }
        if (icon != null) {
            body.put("icon", icon);
        }
        if (sortNo != null) {
            body.put("sortNo", sortNo);
        }
        if (visible != null) {
            body.put("visible", visible);
        }
        if (status != null) {
            body.put("status", status);
        }
        return body;
    }

    private Map<String, Object> dictBody(String dictType, String dictCode, String dictLabel,
                                         Integer sortNo, String tagType, Integer status) {
        Map<String, Object> body = new LinkedHashMap<String, Object>();
        if (dictType != null) {
            body.put("dictType", dictType);
        }
        if (dictCode != null) {
            body.put("dictCode", dictCode);
        }
        if (dictLabel != null) {
            body.put("dictLabel", dictLabel);
        }
        if (sortNo != null) {
            body.put("sortNo", sortNo);
        }
        if (tagType != null) {
            body.put("tagType", tagType);
        }
        if (status != null) {
            body.put("status", status);
        }
        return body;
    }

    private Map<String, Object> call(MockHttpServletRequestBuilder builder, Map<String, Object> body, long userId)
            throws Exception {
        builder.header("Authorization", token(userId, userId == ADMIN ? "admin" : "wang.fang"));
        if (body != null) {
            builder.contentType(MediaType.APPLICATION_JSON).content(JsonUtils.toJson(body));
        }
        MockHttpServletResponse response = mockMvc.perform(builder).andReturn().getResponse();
        assertEquals(200, response.getStatus(), "统一 HTTP 200 + body.code：" + response.getContentAsString());
        return JsonUtils.parseMap(response.getContentAsString());
    }

    private String token(long userId, String username) {
        return "Bearer " + tokenService.issue(Long.valueOf(userId), username);
    }

    private List<Map<String, Object>> roleList(long userId) throws Exception {
        Map<String, Object> resp = call(get("/api/v1/roles"), null, userId);
        assertEquals(0, code(resp), "角色列表应成功：" + resp);
        return list(resp);
    }

    private List<String> menuIdsOf(String roleId) throws Exception {
        Map<String, Object> resp = call(get("/api/v1/roles/" + roleId), null, ADMIN);
        assertEquals(0, code(resp), "角色详情应成功：" + resp);
        Object menuIds = data(resp).get("menuIds");
        assertTrue(menuIds instanceof List, "详情必须返回 menuIds 数组：" + resp);
        List<String> result = new ArrayList<String>();
        for (Object item : (List<?>) menuIds) {
            result.add(String.valueOf(item));
        }
        return result;
    }

    private boolean roleMenuRelationExists(String roleId, String menuId) {
        List<SysRoleMenu> rows = sysRoleMenuMapper.selectList(new QueryWrapper<SysRoleMenu>()
                .eq("role_id", Long.valueOf(roleId)).eq("menu_id", Long.valueOf(menuId)));
        return !rows.isEmpty();
    }

    private List<Map<String, Object>> menuTree(long userId) throws Exception {
        Map<String, Object> resp = call(get("/api/v1/menus/tree"), null, userId);
        assertEquals(0, code(resp), "菜单树应成功：" + resp);
        return list(resp);
    }

    private Map<String, Object> findRole(List<Map<String, Object>> roles, String roleCode) {
        for (Map<String, Object> role : roles) {
            if (roleCode.equals(role.get("roleCode"))) {
                return role;
            }
        }
        return null;
    }

    private Map<String, Object> findDict(List<Map<String, Object>> items, String dictCode) {
        for (Map<String, Object> item : items) {
            if (dictCode.equals(item.get("dictCode"))) {
                return item;
            }
        }
        return null;
    }

    private Map<String, Object> findType(List<Map<String, Object>> types, String dictType) {
        for (Map<String, Object> type : types) {
            if (dictType.equals(type.get("dictType"))) {
                return type;
            }
        }
        return null;
    }

    /** 深度优先查找菜单树节点（含 children 嵌套）。 */
    @SuppressWarnings("unchecked")
    private Map<String, Object> findNode(List<Map<String, Object>> nodes, String menuName) {
        for (Map<String, Object> node : nodes) {
            if (menuName.equals(node.get("menuName"))) {
                return node;
            }
            Object children = node.get("children");
            if (children instanceof List) {
                Map<String, Object> found = findNode((List<Map<String, Object>>) children, menuName);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private int code(Map<String, Object> body) {
        return ((Number) body.get("code")).intValue();
    }

    private String msg(Map<String, Object> body) {
        Object msg = body.get("msg");
        return msg == null ? "" : String.valueOf(msg);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> data(Map<String, Object> body) {
        Object data = body.get("data");
        return data instanceof Map ? (Map<String, Object>) data : new LinkedHashMap<String, Object>();
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> list(Map<String, Object> body) {
        Object data = body.get("data");
        assertTrue(data instanceof List, "data 必须是数组：" + body);
        return (List<Map<String, Object>>) data;
    }
}
