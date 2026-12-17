package com.ac.system;

import com.ac.common.security.CurrentUser;
import com.ac.common.security.TokenService;
import com.ac.common.util.JsonUtils;
import com.ac.flow.instance.entity.FlowInstance;
import com.ac.flow.instance.mapper.FlowInstanceMapper;
import com.ac.system.entity.SysDept;
import com.ac.system.entity.SysRoleDept;
import com.ac.system.entity.SysUser;
import com.ac.system.mapper.SysDeptMapper;
import com.ac.system.mapper.SysRoleDeptMapper;
import com.ac.system.mapper.SysUserMapper;
import com.ac.system.service.DataScope;
import com.ac.system.service.DataScopeService;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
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
import java.time.LocalDate;
import java.time.LocalDateTime;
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
 * 数据权限（需求 9.2 data_scope）契约测试。
 *
 * <p>覆盖：</p>
 * 1) sys_role_dept 存储：dataScope=5 保存/回显 deptIds（唯一键不含 deleted，清空后再分配需复活旧行）、
 *    不存在的部门 40001 且不破坏已存范围、dataScope!=5 忽略并清空 sys_role_dept、角色列表不返回 deptIds；
 * 2) dataScope=3（本部门及以下）：测试里给技术部(2)挂一个子部门(9001)与一个停用子部门(9003)，
 *    /users 只返回本部门及子孙部门用户（含停用部门）、/instances/{id} 可看本部门非参与人实例、
 *    其他部门 40300、/reports/overview 与 /reports/trend 只统计范围内实例；
 * 3) dataScope=4 仅本人：/users 只有自己、超范围详情 40300；
 * 4) dataScope=5 自定义部门：只看到指定部门用户/实例；自定义部门为空时除本人外什么都看不到；
 * 5) dataScope=1 或 admin（perms 含 *）不受限；
 * 6) 参与人（发起人/处理人/抄送人）可见性优先于数据权限，即使部门不在范围；
 * 7) /instances/mine 的 canWithdraw：未处理=true，领导已同意（实例仍审批中）=false，与详情一致；
 * 8) DataScopeService 合并规则：2/3/5 并集 + 本人可见、全 4 退化为仅本人、停用角色不参与、
 *    perms 含 * 直接 ALL、scope=5 为空不等于 selfOnly。
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:ac_data_scope_test;MODE=MySQL;DATABASE_TO_UPPER=FALSE;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver"
})
@AutoConfigureMockMvc
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class DataScopeApiTest {

    private static final long ADMIN = 1001L;
    private static final long ZHANG_LEI = 1002L;
    private static final long LI_NA = 1003L;
    private static final long WANG_FANG = 1004L;
    private static final long ZHAO_MIN = 1005L;

    /** 测试里临时挂到技术部(2) 下的子部门（结构验证「及以下」递归）。 */
    private static final long SUB_DEPT_ID = 9001L;
    /** 技术部(2) 下的停用子部门：按部门树结构仍计入范围。 */
    private static final long DISABLED_SUB_DEPT_ID = 9003L;
    private static final long SUB_USER_ID = 9002L;
    private static final long DISABLED_SUB_USER_ID = 9004L;

    /** 直接落库的实例（无任务/抄送/记录，只有发起人，用于验证「非参与人但部门在范围」）。 */
    private static final long TECH_INSTANCE_ID = 8001L;
    private static final long HR_INSTANCE_ID = 8002L;

    private static final String MENU_USER_LIST = "6";
    private static final String EMPLOYEE_ROLE = "3";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private TokenService tokenService;

    @Autowired
    private SysDeptMapper sysDeptMapper;

    @Autowired
    private SysUserMapper sysUserMapper;

    @Autowired
    private FlowInstanceMapper flowInstanceMapper;

    @Autowired
    private SysRoleDeptMapper sysRoleDeptMapper;

    @Autowired
    private DataScopeService dataScopeService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    // ==================== 1. 自定义部门范围存储 ====================

    @Test
    @Order(1)
    void roleDeptStorageAndValidation() throws Exception {
        // dataScope=5 保存 deptIds（去重、按 deptId 升序）；角色列表不返回 deptIds；详情返回 deptIds
        String roleId = createRole("DS_CUSTOM_STORE", 5, Arrays.asList("3", "2", "2"), null);
        Map<String, Object> detail = data(call(get("/api/v1/roles/" + roleId), null, ADMIN));
        assertEquals(Arrays.asList("2", "3"), detail.get("deptIds"), "详情 deptIds 必须去重升序：" + detail);
        assertEquals(Arrays.asList(), detail.get("menuIds"), "未传 menuIds 时 menuIds 为空数组");

        Map<String, Object> listed = findRole(roleList(), "DS_CUSTOM_STORE");
        assertNotNull(listed, "列表应有新建角色");
        assertFalse(listed.containsKey("deptIds"), "角色列表不返回 deptIds：" + listed);

        // 清空后再分配已逻辑删除过的 (role, 2)：唯一键不含 deleted，必须复活旧行而不是 INSERT
        Map<String, Object> clear = new LinkedHashMap<String, Object>();
        clear.put("deptIds", new ArrayList<String>());
        assertEquals(0, code(call(put("/api/v1/roles/" + roleId), clear, ADMIN)), "清空 deptIds 应成功");
        assertEquals(Arrays.asList(), deptIdsOf(roleId), "清空后 deptIds 应为 []");

        Map<String, Object> revive = new LinkedHashMap<String, Object>();
        revive.put("deptIds", Arrays.asList("2"));
        assertEquals(0, code(call(put("/api/v1/roles/" + roleId), revive, ADMIN)),
                "重新分配已逻辑删除的部门关联必须复活旧行，不能撞唯一键");
        assertEquals(Arrays.asList("2"), deptIdsOf(roleId));

        // 不存在的部门 → 40001，且原范围不被破坏
        Map<String, Object> bad = new LinkedHashMap<String, Object>();
        bad.put("deptIds", Arrays.asList("2", "999999"));
        Map<String, Object> badResp = call(put("/api/v1/roles/" + roleId), bad, ADMIN);
        assertEquals(40001, code(badResp), "不存在的部门必须 40001：" + badResp);
        assertTrue(msg(badResp).contains("部门不存在"), "msg 应说明部门不存在：" + badResp);
        assertEquals(Arrays.asList("2"), deptIdsOf(roleId), "失败的分配不得破坏原有范围");

        // 新建时带不存在的部门 → 40001
        Map<String, Object> badCreate = call(post("/api/v1/roles"),
                roleBody("DS_CUSTOM_BAD", "非法部门", 5, Arrays.asList("999999"), null), ADMIN);
        assertEquals(40001, code(badCreate), "新建角色带不存在的部门必须 40001：" + badCreate);

        // dataScope!=5 时忽略 deptIds：新建与修改都不落 sys_role_dept
        String scope3RoleId = createRole("DS_IGNORE_DEPTS", 3, Arrays.asList("2", "3"), null);
        assertEquals(Arrays.asList(), deptIdsOf(scope3RoleId), "dataScope=3 时 deptIds 必须被忽略");
        Map<String, Object> toCustom = new LinkedHashMap<String, Object>();
        toCustom.put("dataScope", 5);
        toCustom.put("deptIds", Arrays.asList("3"));
        assertEquals(0, code(call(put("/api/v1/roles/" + scope3RoleId), toCustom, ADMIN)));
        assertEquals(Arrays.asList("3"), deptIdsOf(scope3RoleId));

        // 从 5 改回 3：即使传了 deptIds 也必须忽略并清空该角色的 sys_role_dept
        Map<String, Object> backTo3 = new LinkedHashMap<String, Object>();
        backTo3.put("dataScope", 3);
        backTo3.put("deptIds", Arrays.asList("2"));
        assertEquals(0, code(call(put("/api/v1/roles/" + scope3RoleId), backTo3, ADMIN)),
                "dataScope 改回 3 应成功");
        assertEquals(Arrays.asList(), deptIdsOf(scope3RoleId), "dataScope!=5 必须清空 sys_role_dept");
        Long active = sysRoleDeptMapper.selectCount(new QueryWrapper<SysRoleDept>()
                .eq("role_id", Long.valueOf(scope3RoleId)));
        assertEquals(0L, active.longValue(), "dataScope=3 后该角色不应再有未删除的 sys_role_dept 行");
    }

    // ==================== 2. dataScope=3 本部门及以下 ====================

    @Test
    @Order(2)
    void deptScope3CoversOwnDeptAndDescendantsAcrossUsersInstancesAndReports() throws Exception {
        ensureFixture();
        String roleId = createRole("DS_SCOPE3", 3, null, Arrays.asList(MENU_USER_LIST));
        assignRoles(ZHANG_LEI, EMPLOYEE_ROLE, roleId);

        // /users：只含技术部(2)及子部门(9001)、停用子部门(9003) 的用户 + 本人
        Map<String, Object> page = data(call(get("/api/v1/users").param("pageSize", "50"), null, ZHANG_LEI));
        List<String> ids = userIds(page);
        assertEquals(4L, ((Number) page.get("total")).longValue(), "范围应正好 4 个用户：" + ids);
        assertTrue(ids.containsAll(Arrays.asList("1002", "1004", "9002", "9004")),
                "必须包含本部门/子部门/停用子部门用户与本人：" + ids);
        assertFalse(ids.contains("1001"), "总部(1)不在范围：" + ids);
        assertFalse(ids.contains("1003") || ids.contains("1005"), "人事部(3)不在范围：" + ids);

        // 原有筛选照旧叠加：keyword 只返回范围内匹配项
        Map<String, Object> filtered = data(call(get("/api/v1/users").param("keyword", "王芳"), null, ZHANG_LEI));
        assertEquals(1L, ((Number) filtered.get("total")).longValue(), "keyword 应叠加在数据范围之上");
        assertEquals("1004", userIds(filtered).get(0));

        // /users/{id}：范围内 0，范围外 40300
        assertEquals(0, code(call(get("/api/v1/users/9002"), null, ZHANG_LEI)), "子部门用户详情应可见");
        assertEquals(40300, code(call(get("/api/v1/users/1003"), null, ZHANG_LEI)), "人事部用户详情必须 40300");
        assertEquals(0, code(call(get("/api/v1/users/1002"), null, ZHANG_LEI)), "本人详情始终可见");

        // /instances/{id}：本部门非参与人实例放行；其他部门 40300
        assertEquals(0, code(call(get("/api/v1/instances/" + TECH_INSTANCE_ID), null, ZHANG_LEI)),
                "技术部实例（非参与人）应被数据范围放行");
        assertEquals(40300, code(call(get("/api/v1/instances/" + HR_INSTANCE_ID), null, ZHANG_LEI)),
                "人事部实例（非参与人且部门不在范围）必须 40300");

        // /reports/overview：todayStart 只统计范围内实例
        LocalDate today = LocalDate.now();
        long expectedToday = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM flow_instance WHERE deleted = 0 AND start_time >= ? AND start_time < ? "
                        + "AND (dept_id IN (2, 9001, 9003) OR initiator_id = ?)",
                Long.class, Timestamp.valueOf(today.atStartOfDay()),
                Timestamp.valueOf(today.plusDays(1).atStartOfDay()), ZHANG_LEI).longValue();
        Map<String, Object> overviewResp = call(get("/api/v1/reports/overview"), null, ZHANG_LEI);
        assertEquals(0, code(overviewResp), "非 ALL 用户访问概览应成功：" + overviewResp);
        Map<String, Object> overview = data(overviewResp);
        assertEquals(expectedToday, ((Number) overview.get("todayStart")).longValue(),
                "概览 todayStart 必须只统计数据范围内实例：" + overview);

        // /reports/trend：当日发起量与概览口径一致
        Map<String, Object> trendResp = call(get("/api/v1/reports/trend")
                .param("startDate", today.toString()).param("endDate", today.toString()), null, ZHANG_LEI);
        assertEquals(0, code(trendResp), "趋势应成功：" + trendResp);
        List<Map<String, Object>> points = dataList(trendResp);
        assertEquals(1, points.size());
        assertEquals(expectedToday, ((Number) points.get(0).get("startCount")).longValue(),
                "趋势当日发起量必须与范围口径一致：" + points);

        // /reports/by-dept：只出现范围内部门（不得出现人事部 3）
        Map<String, Object> byDeptResp = call(get("/api/v1/reports/by-dept"), null, ZHANG_LEI);
        assertEquals(0, code(byDeptResp), "部门对比应成功：" + byDeptResp);
        for (Map<String, Object> row : dataList(byDeptResp)) {
            String deptId = String.valueOf(row.get("deptId"));
            assertTrue(Arrays.asList("2", "9001", "9003").contains(deptId),
                    "部门对比不得出现范围外部门：" + row);
        }

        // 其余报表接口在范围内正常返回（by-user 仍要求 system:user:list，本角色已授予）
        assertEquals(0, code(call(get("/api/v1/reports/by-flow"), null, ZHANG_LEI)), "by-flow 应成功");
        assertEquals(0, code(call(get("/api/v1/reports/by-user"), null, ZHANG_LEI)), "by-user 应成功（有权限）");
        assertEquals(0, code(call(get("/api/v1/reports/node-cost"), null, ZHANG_LEI)), "node-cost 应成功");

        // admin（ALL）的部门对比仍能看到人事部（不受限）
        List<Map<String, Object>> adminRows = dataList(call(get("/api/v1/reports/by-dept"), null, ADMIN));
        List<String> adminDepts = new ArrayList<String>();
        for (Map<String, Object> row : adminRows) {
            adminDepts.add(String.valueOf(row.get("deptId")));
        }
        assertTrue(adminDepts.contains("3"), "admin 的部门对比应包含人事部（不受限）：" + adminDepts);
    }

    // ==================== 3. dataScope=4 仅本人 ====================

    @Test
    @Order(3)
    void deptScope4SeesOnlySelf() throws Exception {
        ensureFixture();
        String roleId = createRole("DS_SCOPE4", 4, null, Arrays.asList(MENU_USER_LIST));
        assignRoles(ZHANG_LEI, EMPLOYEE_ROLE, roleId);

        Map<String, Object> page = data(call(get("/api/v1/users").param("pageSize", "50"), null, ZHANG_LEI));
        List<String> ids = userIds(page);
        assertEquals(1L, ((Number) page.get("total")).longValue(), "仅本人只应返回自己：" + ids);
        assertEquals("1002", ids.get(0));
        assertEquals(40300, code(call(get("/api/v1/users/1004"), null, ZHANG_LEI)),
                "同部门他人详情也必须 40300（仅本人）");
        assertEquals(40300, code(call(get("/api/v1/instances/" + TECH_INSTANCE_ID), null, ZHANG_LEI)),
                "同部门非参与人实例也不可见（仅本人）");
        assertEquals(40300, code(call(get("/api/v1/instances/" + HR_INSTANCE_ID), null, ZHANG_LEI)));
    }

    // ==================== 4. dataScope=5 自定义部门 ====================

    @Test
    @Order(4)
    void deptScope5CustomDeptSeesOnlyConfiguredDepts() throws Exception {
        ensureFixture();
        String roleId = createRole("DS_SCOPE5", 5, Arrays.asList("3"), Arrays.asList(MENU_USER_LIST));
        assignRoles(ZHANG_LEI, roleId);
        assertEquals(Arrays.asList("3"), deptIdsOf(roleId), "自定义范围应回显 deptIds=[3]");

        Map<String, Object> page = data(call(get("/api/v1/users").param("pageSize", "50"), null, ZHANG_LEI));
        List<String> ids = userIds(page);
        assertEquals(3L, ((Number) page.get("total")).longValue(), "只应看到人事部用户+本人：" + ids);
        assertTrue(ids.containsAll(Arrays.asList("1002", "1003", "1005")), "自定义部门 3 的用户 + 本人：" + ids);
        assertFalse(ids.contains("1004") || ids.contains("9002"), "非自定义部门的用户不可见：" + ids);

        assertEquals(0, code(call(get("/api/v1/instances/" + HR_INSTANCE_ID), null, ZHANG_LEI)),
                "自定义部门 3 的实例（非参与人）应可见");
        assertEquals(40300, code(call(get("/api/v1/instances/" + TECH_INSTANCE_ID), null, ZHANG_LEI)),
                "自定义范围之外的技术部实例必须 40300");

        // 自定义部门为空：除本人外什么都看不到（selfOnly 仍为 false，但可见结果等同仅本人）
        Map<String, Object> empty = new LinkedHashMap<String, Object>();
        empty.put("deptIds", new ArrayList<String>());
        assertEquals(0, code(call(put("/api/v1/roles/" + roleId), empty, ADMIN)), "清空自定义部门应成功");
        Map<String, Object> emptyPage = data(call(get("/api/v1/users").param("pageSize", "50"), null, ZHANG_LEI));
        assertEquals(1L, ((Number) emptyPage.get("total")).longValue(), "自定义部门为空时只看到自己");
        assertEquals("1002", userIds(emptyPage).get(0));
        assertEquals(40300, code(call(get("/api/v1/instances/" + HR_INSTANCE_ID), null, ZHANG_LEI)),
                "自定义部门为空时非本人实例均不可见");
        assertEquals(0, code(call(get("/api/v1/users/1002"), null, ZHANG_LEI)), "本人始终可见");
    }

    // ==================== 5. dataScope=1 与 admin 不受限 ====================

    @Test
    @Order(5)
    void deptScope1AndAdminAreUnrestricted() throws Exception {
        ensureFixture();
        String roleId = createRole("DS_SCOPE1", 1, null, Arrays.asList(MENU_USER_LIST));
        assignRoles(ZHANG_LEI, roleId);

        Map<String, Object> page = data(call(get("/api/v1/users").param("pageSize", "50"), null, ZHANG_LEI));
        List<String> ids = userIds(page);
        assertEquals(7L, ((Number) page.get("total")).longValue(), "scope=1 应看到全部 7 个用户：" + ids);
        assertEquals(0, code(call(get("/api/v1/users/1001"), null, ZHANG_LEI)), "scope=1 可看总部用户详情");
        assertEquals(0, code(call(get("/api/v1/instances/" + HR_INSTANCE_ID), null, ZHANG_LEI)),
                "scope=1 可看任意部门非参与人实例");

        // admin（perms 含 "*"）不受限
        Map<String, Object> adminPage = data(call(get("/api/v1/users").param("pageSize", "50"), null, ADMIN));
        assertEquals(7L, ((Number) adminPage.get("total")).longValue(), "admin 应看到全部用户");
        assertEquals(0, code(call(get("/api/v1/users/9004"), null, ADMIN)), "admin 可看任意用户详情");
        assertEquals(0, code(call(get("/api/v1/instances/" + HR_INSTANCE_ID), null, ADMIN)),
                "admin 可看任意实例详情");
    }

    // ==================== 6. 参与人优先于数据权限 ====================

    @Test
    @Order(6)
    void participantSeesDetailEvenWhenDeptOutOfScope() throws Exception {
        assignRoles(ZHANG_LEI, EMPLOYEE_ROLE);
        String title = "数据范围-参与人优先-" + System.nanoTime();
        // 王芳(技术部) 发起 2 天请假：直属主管是张雷（处理人），并手动抄送赵敏（人事部）
        String instanceId = submitLeave(WANG_FANG, title, 2, Arrays.asList(String.valueOf(ZHAO_MIN)));
        assertNotNull(instanceId);

        // 张雷此时只有 EMPLOYEE（data_scope=4 仅本人），但作为处理人必须能看详情
        assertEquals(0, code(call(get("/api/v1/instances/" + instanceId), null, ZHANG_LEI)),
                "处理人即使部门不在数据范围也必须能看详情");
        // 赵敏（人事部，EMPLOYEE 仅本人）是抄送人，同样能看
        assertEquals(0, code(call(get("/api/v1/instances/" + instanceId), null, ZHAO_MIN)),
                "抄送人即使部门不在数据范围也必须能看详情");
        // 发起人本人当然可见
        assertEquals(0, code(call(get("/api/v1/instances/" + instanceId), null, WANG_FANG)),
                "发起人必须能看自己的实例");
        // 李娜（人事部，非参与人，仅本人）仍 40300
        assertEquals(40300, code(call(get("/api/v1/instances/" + instanceId), null, LI_NA)),
                "非参与人且部门不在范围仍应 40300");
    }

    // ==================== 7. mine 列表 canWithdraw ====================

    @Test
    @Order(7)
    void mineCanWithdrawMatchesDetail() throws Exception {
        assignRoles(ZHANG_LEI, EMPLOYEE_ROLE);
        String title = "数据范围-撤回判定-" + System.nanoTime();
        // 3 天请假：主管同意后进入人事审批节点，实例仍审批中（status=1）
        String instanceId = submitLeave(WANG_FANG, title, 3, null);

        Map<String, Object> mineBefore = mineRow(WANG_FANG, title);
        assertEquals(Boolean.TRUE, mineBefore.get("canWithdraw"),
                "第一个审批节点尚未处理时 mine 列表 canWithdraw 必须为 true：" + mineBefore);
        assertEquals(true, data(call(get("/api/v1/instances/" + instanceId), null, WANG_FANG))
                .get("canWithdraw"), "详情 canWithdraw 与列表一致");

        // 张雷（直属主管）同意：实例仍是审批中，但已有 APPROVE 记录 → 不可撤回
        Map<String, Object> todo = onlyTodo(ZHANG_LEI, title);
        Map<String, Object> approved = postAction(ZHANG_LEI, String.valueOf(todo.get("taskId")),
                "approve", "{\"opinion\":\"同意\"}");
        assertEquals(0, code(approved), "主管同意应成功：" + approved);
        assertEquals(1, ((Number) data(approved).get("instanceStatus")).intValue(),
                "3 天请假主管同意后仍停留在人事审批节点（status=1）");

        Map<String, Object> mineAfter = mineRow(WANG_FANG, title);
        assertEquals(1, ((Number) mineAfter.get("status")).intValue(), "实例仍审批中");
        assertEquals(Boolean.FALSE, mineAfter.get("canWithdraw"),
                "已有同意记录后 mine 列表 canWithdraw 必须为 false：" + mineAfter);
        assertEquals(false, data(call(get("/api/v1/instances/" + instanceId), null, WANG_FANG))
                .get("canWithdraw"), "详情 canWithdraw 同步为 false");
    }

    // ==================== 8. DataScopeService 合并规则 ====================

    @Test
    @Order(8)
    void resolveMergesRolesAndHandlesDisabledRoles() throws Exception {
        ensureFixture();
        CurrentUser zhang = new CurrentUser();
        zhang.setId(Long.valueOf(ZHANG_LEI));
        zhang.setDeptId(Long.valueOf(2));
        zhang.setPerms(new ArrayList<String>(Arrays.asList("system:user:list")));

        // 仅 EMPLOYEE(scope=4)：退化为仅本人
        assignRoles(ZHANG_LEI, EMPLOYEE_ROLE);
        DataScope self = dataScopeService.resolve(zhang);
        assertFalse(self.isAll());
        assertTrue(self.selfOnly(), "只有 scope=4 角色时应 selfOnly");
        assertTrue(self.deptIds().isEmpty(), "selfOnly 无部门范围");
        assertTrue(self.canSee(Long.valueOf(2), Long.valueOf(ZHANG_LEI), Long.valueOf(ZHANG_LEI)),
                "仅本人时自己可见");
        assertFalse(self.canSee(Long.valueOf(2), Long.valueOf(WANG_FANG), Long.valueOf(ZHANG_LEI)),
                "仅本人时同部门他人不可见");

        // scope=3 + scope=4：scope=3 提供 本部门(2)+子孙(9001,9003)，scope=4 不贡献部门
        String scope3 = createRole("DS_MERGE_3", 3, null, null);
        assignRoles(ZHANG_LEI, EMPLOYEE_ROLE, scope3);
        DataScope merged3 = dataScopeService.resolve(zhang);
        assertFalse(merged3.isAll());
        assertFalse(merged3.selfOnly(), "有部门范围后不是 selfOnly");
        assertEquals(new java.util.LinkedHashSet<Long>(Arrays.asList(2L, SUB_DEPT_ID, DISABLED_SUB_DEPT_ID)),
                merged3.deptIds(), "scope=3 应含本部门与全部子孙部门（含停用部门）");
        assertTrue(merged3.canSee(Long.valueOf(3), Long.valueOf(ZHANG_LEI), Long.valueOf(ZHANG_LEI)),
                "本人始终可见（即使记录部门在范围外）");
        assertFalse(merged3.canSee(Long.valueOf(3), Long.valueOf(LI_NA), Long.valueOf(ZHANG_LEI)),
                "范围外部门的他人不可见");

        // scope=2 + scope=5(3)：并集 {2, 3}；本人可见
        String scope2 = createRole("DS_MERGE_2", 2, null, null);
        String scope5 = createRole("DS_MERGE_5", 5, Arrays.asList("3"), null);
        assignRoles(ZHANG_LEI, scope2, scope5, EMPLOYEE_ROLE);
        DataScope merged25 = dataScopeService.resolve(zhang);
        assertEquals(new java.util.LinkedHashSet<Long>(Arrays.asList(2L, 3L)), merged25.deptIds(),
                "scope=2 与 scope=5 取并集");
        assertTrue(merged25.canSee(Long.valueOf(2), Long.valueOf(WANG_FANG), Long.valueOf(ZHANG_LEI)));
        assertTrue(merged25.canSee(Long.valueOf(3), Long.valueOf(LI_NA), Long.valueOf(ZHANG_LEI)));
        assertFalse(merged25.canSee(Long.valueOf(1), Long.valueOf(ADMIN), Long.valueOf(ZHANG_LEI)),
                "总部(1)不在并集范围");

        // scope=5 为空：不是 selfOnly（确实配置了部门范围，只是为空），但可见结果等同仅本人
        String emptyScope5 = createRole("DS_MERGE_5_EMPTY", 5, new ArrayList<String>(), null);
        assignRoles(ZHANG_LEI, emptyScope5, EMPLOYEE_ROLE);
        DataScope empty = dataScopeService.resolve(zhang);
        assertFalse(empty.selfOnly(), "scope=5 为空不等于退化为仅本人");
        assertTrue(empty.deptIds().isEmpty());
        assertFalse(empty.canSee(Long.valueOf(2), Long.valueOf(WANG_FANG), Long.valueOf(ZHANG_LEI)));

        // 任一启用角色 scope=1 → ALL
        String scope1 = createRole("DS_MERGE_1", 1, null, null);
        assignRoles(ZHANG_LEI, EMPLOYEE_ROLE, scope1);
        assertTrue(dataScopeService.resolve(zhang).isAll(), "任一启用角色 scope=1 即 ALL");

        // 停用角色（status=0）不参与合并：停用的 scope=1 不会放行
        String disabledScope1 = createRoleWithStatus("DS_MERGE_DISABLED", 1, 0, null);
        assignRoles(ZHANG_LEI, EMPLOYEE_ROLE, disabledScope1);
        DataScope withDisabled = dataScopeService.resolve(zhang);
        assertFalse(withDisabled.isAll(), "停用角色不参与数据范围合并");
        assertTrue(withDisabled.selfOnly(), "只有停用 scope=1 + EMPLOYEE 时退化为仅本人");

        // perms 含 "*" 直接 ALL（无需任何角色）
        CurrentUser admin = new CurrentUser();
        admin.setId(Long.valueOf(ADMIN));
        admin.setDeptId(Long.valueOf(1));
        admin.setPerms(new ArrayList<String>(Arrays.asList("*")));
        assertTrue(dataScopeService.resolve(admin).isAll(), "perms 含 * 的管理员不受限");

        // 收尾：还原张雷的角色
        assignRoles(ZHANG_LEI, EMPLOYEE_ROLE);
    }

    // ==================== 测试辅助 ====================

    /** 幂等造测试数据：技术部(2) 下的子部门/停用子部门、两个部门内用户、两个直接落库实例。 */
    private void ensureFixture() {
        if (sysDeptMapper.selectById(Long.valueOf(SUB_DEPT_ID)) == null) {
            SysDept sub = new SysDept();
            sub.setId(Long.valueOf(SUB_DEPT_ID));
            sub.setParentId(Long.valueOf(2));
            sub.setDeptCode("DS_TECH_SUB");
            sub.setDeptName("技术子部");
            sub.setSortNo(Integer.valueOf(9));
            sub.setStatus(Integer.valueOf(1));
            sysDeptMapper.insert(sub);
        }
        if (sysDeptMapper.selectById(Long.valueOf(DISABLED_SUB_DEPT_ID)) == null) {
            SysDept disabled = new SysDept();
            disabled.setId(Long.valueOf(DISABLED_SUB_DEPT_ID));
            disabled.setParentId(Long.valueOf(2));
            disabled.setDeptCode("DS_TECH_OFF");
            disabled.setDeptName("技术停用子部");
            disabled.setSortNo(Integer.valueOf(10));
            disabled.setStatus(Integer.valueOf(0));
            sysDeptMapper.insert(disabled);
        }
        if (sysUserMapper.selectById(Long.valueOf(SUB_USER_ID)) == null) {
            insertUser(SUB_USER_ID, "ds.sub", "子部门员工", SUB_DEPT_ID);
        }
        if (sysUserMapper.selectById(Long.valueOf(DISABLED_SUB_USER_ID)) == null) {
            insertUser(DISABLED_SUB_USER_ID, "ds.off", "停用子部员工", DISABLED_SUB_DEPT_ID);
        }
        ensureInstance(TECH_INSTANCE_ID, "DS-TECH-8001", "范围-技术部实例", WANG_FANG, "王芳", 2L, "技术部");
        ensureInstance(HR_INSTANCE_ID, "DS-HR-8002", "范围-人事部实例", ZHAO_MIN, "赵敏", 3L, "人事部");
    }

    private void insertUser(long id, String username, String realName, long deptId) {
        SysUser user = new SysUser();
        user.setId(Long.valueOf(id));
        user.setUsername(username);
        user.setPassword("test-password-hash");
        user.setSalt("0123456789abcdef0123456789abcdef");
        user.setRealName(realName);
        user.setUserNo(String.valueOf(id));
        user.setDeptId(Long.valueOf(deptId));
        user.setStatus(Integer.valueOf(1));
        sysUserMapper.insert(user);
    }

    /** 直接落库一个审批中实例：没有任务、抄送与审批记录，因此除发起人外无人是参与人。 */
    private void ensureInstance(long id, String instanceNo, String title, long initiatorId, String initiatorName,
                                long deptId, String deptName) {
        if (flowInstanceMapper.selectById(Long.valueOf(id)) != null) {
            return;
        }
        FlowInstance instance = new FlowInstance();
        instance.setId(Long.valueOf(id));
        instance.setInstanceNo(instanceNo);
        instance.setFlowCode("leave_flow");
        instance.setFlowName("请假审批");
        instance.setFlowVersion(Integer.valueOf(1));
        instance.setFormCode("leave_form");
        instance.setFormVersion(Integer.valueOf(1));
        instance.setTitle(title);
        instance.setFormDataJson("{}");
        instance.setFormSchemaJson("{}");
        instance.setInitiatorId(Long.valueOf(initiatorId));
        instance.setInitiatorName(initiatorName);
        instance.setDeptId(Long.valueOf(deptId));
        instance.setDeptName(deptName);
        instance.setCurrentNodeCode("n_leader");
        instance.setCurrentNodeName("直属主管审批");
        instance.setStatus(Integer.valueOf(1));
        instance.setStartTime(LocalDateTime.now());
        flowInstanceMapper.insert(instance);
    }

    private String createRole(String roleCode, int dataScope, List<String> deptIds, List<String> menuIds)
            throws Exception {
        return createRoleWithStatus(roleCode, dataScope, 1, deptIds, menuIds);
    }

    private String createRoleWithStatus(String roleCode, int dataScope, int status, List<String> deptIds)
            throws Exception {
        return createRoleWithStatus(roleCode, dataScope, status, deptIds, null);
    }

    private String createRoleWithStatus(String roleCode, int dataScope, int status, List<String> deptIds,
                                        List<String> menuIds) throws Exception {
        Map<String, Object> body = roleBody(roleCode, roleCode + "名称", dataScope, null, null);
        body.put("status", Integer.valueOf(status));
        if (deptIds != null) {
            body.put("deptIds", deptIds);
        }
        if (menuIds != null) {
            body.put("menuIds", menuIds);
        }
        Map<String, Object> resp = call(post("/api/v1/roles"), body, ADMIN);
        assertEquals(0, code(resp), "创建角色 " + roleCode + " 应成功：" + resp);
        Object id = data(resp).get("id");
        assertTrue(id instanceof String, "角色 id 必须为字符串：" + id);
        return String.valueOf(id);
    }

    private void assignRoles(long userId, String... roleIds) throws Exception {
        Map<String, Object> body = new LinkedHashMap<String, Object>();
        body.put("roleIds", new ArrayList<String>(Arrays.asList(roleIds)));
        Map<String, Object> resp = call(put("/api/v1/users/" + userId), body, ADMIN);
        assertEquals(0, code(resp), "重新分配 " + userId + " 的角色应成功：" + resp);
    }

    private Map<String, Object> roleBody(String roleCode, String roleName, int dataScope,
                                         List<String> deptIds, Integer sortNo) {
        Map<String, Object> body = new LinkedHashMap<String, Object>();
        body.put("roleCode", roleCode);
        body.put("roleName", roleName);
        body.put("dataScope", Integer.valueOf(dataScope));
        if (sortNo != null) {
            body.put("sortNo", sortNo);
        }
        if (deptIds != null) {
            body.put("deptIds", deptIds);
        }
        return body;
    }

    private List<Map<String, Object>> roleList() throws Exception {
        Map<String, Object> resp = call(get("/api/v1/roles"), null, ADMIN);
        assertEquals(0, code(resp), "角色列表应成功：" + resp);
        return dataList(resp);
    }

    private List<String> deptIdsOf(String roleId) throws Exception {
        Map<String, Object> resp = call(get("/api/v1/roles/" + roleId), null, ADMIN);
        assertEquals(0, code(resp), "角色详情应成功：" + resp);
        Object value = data(resp).get("deptIds");
        assertTrue(value instanceof List, "详情必须返回 deptIds 数组：" + resp);
        List<String> result = new ArrayList<String>();
        for (Object item : (List<?>) value) {
            result.add(String.valueOf(item));
        }
        return result;
    }

    private Map<String, Object> findRole(List<Map<String, Object>> roles, String roleCode) {
        for (Map<String, Object> role : roles) {
            if (roleCode.equals(role.get("roleCode"))) {
                return role;
            }
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    private List<String> userIds(Map<String, Object> page) {
        List<String> ids = new ArrayList<String>();
        Object rows = page.get("list");
        if (rows instanceof List) {
            for (Object row : (List<?>) rows) {
                ids.add(String.valueOf(((Map<String, Object>) row).get("id")));
            }
        }
        return ids;
    }

    private String submitLeave(long initiatorId, String title, int days, List<String> ccUsers) throws Exception {
        Map<String, Object> formData = new LinkedHashMap<String, Object>();
        formData.put("leaveType", "annual");
        formData.put("startDate", "2026-12-15");
        formData.put("endDate", "2026-12-16");
        formData.put("days", Integer.valueOf(days));
        formData.put("reason", "数据权限契约用例");
        Map<String, Object> req = new LinkedHashMap<String, Object>();
        req.put("flowCode", "leave_flow");
        req.put("title", title);
        req.put("formData", formData);
        if (ccUsers != null) {
            req.put("ccUsers", ccUsers);
        }
        Map<String, Object> resp = call(post("/api/v1/instances"), req, initiatorId);
        assertEquals(0, code(resp), "发起应成功：" + resp);
        return String.valueOf(data(resp).get("instanceId"));
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> onlyTodo(long userId, String keyword) throws Exception {
        Map<String, Object> resp = call(get("/api/v1/tasks/todo").param("keyword", keyword), null, userId);
        assertEquals(0, code(resp), "待办查询应成功：" + resp);
        Map<String, Object> page = data(resp);
        assertEquals(1L, ((Number) page.get("total")).longValue(), "应恰好 1 条待办：" + page);
        return ((List<Map<String, Object>>) page.get("list")).get(0);
    }

    private Map<String, Object> postAction(long userId, String taskId, String action, String json) throws Exception {
        return body(mockMvc.perform(post("/api/v1/tasks/" + taskId + "/" + action)
                .header("Authorization", token(userId))
                .contentType(MediaType.APPLICATION_JSON)
                .content(json)).andReturn());
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> mineRow(long userId, String keyword) throws Exception {
        Map<String, Object> resp = call(get("/api/v1/instances/mine").param("keyword", keyword)
                .param("pageSize", "10"), null, userId);
        assertEquals(0, code(resp), "mine 列表应成功：" + resp);
        Map<String, Object> page = data(resp);
        assertEquals(1L, ((Number) page.get("total")).longValue(), "应恰好 1 条我发起的记录：" + page);
        return ((List<Map<String, Object>>) page.get("list")).get(0);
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
        return body(result);
    }

    private String token(long userId) {
        String username;
        if (userId == ADMIN) {
            username = "admin";
        } else if (userId == ZHANG_LEI) {
            username = "zhang.lei";
        } else if (userId == LI_NA) {
            username = "li.na";
        } else if (userId == WANG_FANG) {
            username = "wang.fang";
        } else {
            username = "zhao.min";
        }
        return "Bearer " + tokenService.issue(Long.valueOf(userId), username);
    }

    private Map<String, Object> body(MvcResult result) throws Exception {
        return JsonUtils.parseMap(result.getResponse().getContentAsString());
    }

    private int code(Map<String, Object> resp) {
        return ((Number) resp.get("code")).intValue();
    }

    private String msg(Map<String, Object> resp) {
        Object msg = resp.get("msg");
        return msg == null ? "" : String.valueOf(msg);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> data(Map<String, Object> resp) {
        Object value = resp.get("data");
        return value instanceof Map ? (Map<String, Object>) value : new LinkedHashMap<String, Object>();
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> dataList(Map<String, Object> resp) {
        Object value = resp.get("data");
        assertTrue(value instanceof List, "data 必须是数组：" + resp);
        return (List<Map<String, Object>>) value;
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> dataListOf(Map<String, Object> data) {
        return data instanceof List ? (List<Map<String, Object>>) data : new ArrayList<Map<String, Object>>();
    }
}
