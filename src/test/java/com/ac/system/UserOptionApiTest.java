package com.ac.system;

import com.ac.common.security.TokenService;
import com.ac.common.util.JsonUtils;
import com.ac.system.entity.SysUser;
import com.ac.system.mapper.SysUserMapper;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/**
 * 人员选择接口（GET /api/v1/users/options）契约测试。
 *
 * <p>回归点：转办/加签弹窗的选人下拉原先调用 GET /api/v1/users，该方法带 @RequirePerm("system:user:list")，
 * 普通员工（审批人）没有该权限 → 选人直接 40300，功能不可用。本用例钉住以下语义：</p>
 * 1) 普通员工（wang.fang，EMPLOYEE 角色）调 /users/options 返回 code=0（只要求登录）；
 * 2) 同一账号调 /api/v1/users 仍 40300（管理接口权限未被放宽）；
 * 3) 只返回 status=1 且未被逻辑删除的用户；keyword 模糊匹配 username / realName / userNo；
 * 4) limit 默认 50、上限 100，deptName 批量解析（不做 N+1）。
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:ac_user_option_test;MODE=MySQL;DATABASE_TO_UPPER=FALSE;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver"
})
@AutoConfigureMockMvc
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class UserOptionApiTest {

    private static final long WANG_FANG = 1004L;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private TokenService tokenService;

    @Autowired
    private SysUserMapper sysUserMapper;

    /** 普通员工无 system:user:list，但 /users/options 只要求登录：code=0 且能按姓名选中张雷。 */
    @Test
    @Order(1)
    void employeeCanReadOptionsWithoutUserListPerm() throws Exception {
        MockHttpServletResponse response = mockMvc.perform(get("/api/v1/users/options")
                .param("keyword", "张")
                .header("Authorization", token(WANG_FANG, "wang.fang"))).andReturn().getResponse();
        assertEquals(200, response.getStatus(), "只要求登录，HTTP 必须 200");
        Map<String, Object> body = JsonUtils.parseMap(response.getContentAsString());
        assertEquals(0, code(body), "普通员工选人必须成功：" + body);
        List<Map<String, Object>> list = list(body);
        assertEquals(1, list.size(), "keyword=张 应只命中张雷：" + list);
        Map<String, Object> item = list.get(0);
        assertEquals("1002", String.valueOf(item.get("id")), "id 必须序列化为字符串");
        assertEquals("张雷", item.get("realName"));
        assertEquals("zhang.lei", item.get("username"));
        assertEquals("技术部", item.get("deptName"), "deptName 必须由部门表拼出");
    }

    /** 同一普通员工调管理接口 /api/v1/users 仍 40300（权限没有被顺手放宽）。 */
    @Test
    @Order(2)
    void employeeStillGets40300OnUserList() throws Exception {
        MockHttpServletResponse response = mockMvc.perform(get("/api/v1/users")
                .header("Authorization", token(WANG_FANG, "wang.fang"))).andReturn().getResponse();
        Map<String, Object> body = JsonUtils.parseMap(response.getContentAsString());
        assertEquals(40300, code(body), "管理接口必须仍拒绝普通员工：" + body);
    }

    /** keyword 覆盖账号 / 姓名 / 工号三种匹配；空 keyword 不筛。 */
    @Test
    @Order(3)
    void keywordMatchesUsernameRealNameAndUserNo() throws Exception {
        assertEquals(1, optionsCount(WANG_FANG, "zhang", null), "账号模糊匹配");
        assertEquals(1, optionsCount(WANG_FANG, "李", null), "姓名模糊匹配");
        assertEquals(1, optionsCount(WANG_FANG, "0004", null), "工号模糊匹配");
        assertEquals(5, optionsCount(WANG_FANG, null, null), "空 keyword 不筛（演示库 5 个启用用户）");
    }

    /** 停用（status=0）与已逻辑删除的用户不得出现在选人结果里。 */
    @Test
    @Order(4)
    void optionsExcludeDisabledAndLogicallyDeletedUsers() throws Exception {
        insertUser("opt.disabled", "停用用户", Integer.valueOf(0), Long.valueOf(2L));
        assertEquals(0, optionsCount(WANG_FANG, "opt.disabled", null), "status=0 的用户不得返回");

        Long deletedId = insertUser("opt.deleted", "已删用户", Integer.valueOf(1), Long.valueOf(2L));
        sysUserMapper.deleteById(deletedId);
        assertNull(sysUserMapper.selectById(deletedId), "逻辑删除后常规查询不可见");
        assertEquals(0, optionsCount(WANG_FANG, "opt.deleted", null), "已逻辑删除的用户不得返回");
    }

    /** limit 默认 50、上限 100；传 1 生效；非法值按缺省处理。 */
    @Test
    @Order(5)
    void limitDefaultsTo50AndCapsAt100() throws Exception {
        for (int i = 1; i <= 120; i++) {
            insertUser("opt.bulk" + i, "批量用户" + i, Integer.valueOf(1), null);
        }
        assertEquals(50, optionsCount(WANG_FANG, null, null), "不传 limit 默认 50");
        assertEquals(100, optionsCount(WANG_FANG, null, "200"), "limit=200 必须按上限 100 截断");
        assertEquals(1, optionsCount(WANG_FANG, null, "1"), "limit=1 生效");
        assertEquals(50, optionsCount(WANG_FANG, null, "0"), "limit<=0 按缺省 50");
        assertTrue(options(WANG_FANG, null, null).get(0).get("id") instanceof String, "id 必须是字符串");
    }

    // ==================== 测试辅助 ====================

    private int optionsCount(long userId, String keyword, String limit) throws Exception {
        return options(userId, keyword, limit).size();
    }

    private List<Map<String, Object>> options(long userId, String keyword, String limit) throws Exception {
        MockHttpServletRequestBuilder builder =
                get("/api/v1/users/options").header("Authorization", token(userId, "wang.fang"));
        if (keyword != null) {
            builder.param("keyword", keyword);
        }
        if (limit != null) {
            builder.param("limit", limit);
        }
        MockHttpServletResponse response = mockMvc.perform(builder).andReturn().getResponse();
        Map<String, Object> body = JsonUtils.parseMap(response.getContentAsString());
        assertEquals(0, code(body), "选人接口应成功：" + body);
        return list(body);
    }

    private Long insertUser(String username, String realName, Integer status, Long deptId) {
        SysUser user = new SysUser();
        user.setUsername(username);
        user.setPassword("not-a-real-hash");
        user.setSalt("0123456789abcdef0123456789abcdef");
        user.setRealName(realName);
        user.setUserNo("no-" + username);
        user.setDeptId(deptId);
        user.setStatus(status);
        sysUserMapper.insert(user);
        assertNotNull(user.getId(), "插入后必须回填 id");
        return user.getId();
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
