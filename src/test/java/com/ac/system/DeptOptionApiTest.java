package com.ac.system;

import com.ac.common.security.TokenService;
import com.ac.common.util.JsonUtils;
import com.ac.system.entity.SysDept;
import com.ac.system.mapper.SysDeptMapper;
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
 * 部门选择接口（GET /api/v1/depts/options）契约测试。
 *
 * <p>回归点：发起审批页（#/start）的「部门」控件原先调用 GET /api/v1/depts/tree，
 * 该方法带 @RequirePerm("system:dept:list")，普通员工（EMPLOYEE，权限只有 apv:*）没有该权限
 * → 40300，部门只能手工输入。本用例钉住以下语义：</p>
 * 1) 普通员工（wang.fang，EMPLOYEE 角色）调 /depts/options 返回 code=0（只要求登录）；
 * 2) 同一账号调 /api/v1/depts/tree 仍 40300（管理接口权限没有被顺手放宽）；
 * 3) 未登录调 /depts/options 返回 40100；
 * 4) 只返回启用且未被逻辑删除的部门，扁平列表按 sort_no, id 升序，id / parentId 为字符串。
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:ac_dept_option_test;MODE=MySQL;DATABASE_TO_UPPER=FALSE;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver"
})
@AutoConfigureMockMvc
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class DeptOptionApiTest {

    private static final long WANG_FANG = 1004L;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private TokenService tokenService;

    @Autowired
    private SysDeptMapper sysDeptMapper;

    /** 普通员工无 system:dept:list，但 /depts/options 只要求登录：code=0，返回演示库全部 3 个部门。 */
    @Test
    @Order(1)
    void employeeCanReadDeptOptionsWithoutDeptListPerm() throws Exception {
        MockHttpServletResponse response = mockMvc.perform(get("/api/v1/depts/options")
                .header("Authorization", token(WANG_FANG, "wang.fang"))).andReturn().getResponse();
        assertEquals(200, response.getStatus(), "只要求登录，HTTP 必须 200");
        Map<String, Object> body = JsonUtils.parseMap(response.getContentAsString());
        assertEquals(0, code(body), "普通员工读部门选项必须成功：" + body);
        List<Map<String, Object>> list = list(body);
        assertEquals(3, list.size(), "演示库启用部门共 3 个：" + list);
        // 按 sort_no 升序：1 集团总部、2 技术部、3 人事部
        assertEquals("1", String.valueOf(list.get(0).get("id")));
        assertEquals("集团总部", list.get(0).get("deptName"));
        assertEquals("0", String.valueOf(list.get(0).get("parentId")));
        assertEquals("2", String.valueOf(list.get(1).get("id")));
        assertEquals("技术部", list.get(1).get("deptName"));
        assertEquals("1", String.valueOf(list.get(1).get("parentId")));
        assertEquals("3", String.valueOf(list.get(2).get("id")));
        assertEquals("人事部", list.get(2).get("deptName"));
        assertTrue(list.get(0).get("id") instanceof String, "id 必须是字符串（雪花 id）");
        assertTrue(list.get(0).get("parentId") instanceof String, "parentId 必须是字符串");
    }

    /** 同一普通员工调管理接口 /api/v1/depts/tree 仍 40300（权限没有被顺手放宽）。 */
    @Test
    @Order(2)
    void employeeStillGets40300OnDeptTree() throws Exception {
        MockHttpServletResponse response = mockMvc.perform(get("/api/v1/depts/tree")
                .header("Authorization", token(WANG_FANG, "wang.fang"))).andReturn().getResponse();
        Map<String, Object> body = JsonUtils.parseMap(response.getContentAsString());
        assertEquals(40300, code(body), "部门树必须仍拒绝普通员工：" + body);
    }

    /** 未登录：40100（统一 HTTP 200 + 业务错误码）。 */
    @Test
    @Order(3)
    void anonymousGets40100() throws Exception {
        MockHttpServletResponse response = mockMvc.perform(get("/api/v1/depts/options")).andReturn().getResponse();
        assertEquals(200, response.getStatus(), "鉴权错误统一走 HTTP 200 + body.code");
        Map<String, Object> body = JsonUtils.parseMap(response.getContentAsString());
        assertEquals(40100, code(body), "未登录必须 40100：" + body);
    }

    /** 停用（status=0）与已逻辑删除的部门不得出现在选项里。 */
    @Test
    @Order(4)
    void optionsExcludeDisabledAndLogicallyDeletedDepts() throws Exception {
        insertDept("opt.off", "停用部门", Integer.valueOf(0));
        assertEquals(3, optionsCount(WANG_FANG), "status=0 的部门不得返回");

        Long deletedId = insertDept("opt.del", "已删部门", Integer.valueOf(1));
        sysDeptMapper.deleteById(deletedId);
        assertNull(sysDeptMapper.selectById(deletedId), "逻辑删除后常规查询不可见");
        assertEquals(3, optionsCount(WANG_FANG), "已逻辑删除的部门不得返回");
    }

    // ==================== 测试辅助 ====================

    private int optionsCount(long userId) throws Exception {
        return options(userId).size();
    }

    private List<Map<String, Object>> options(long userId) throws Exception {
        MockHttpServletResponse response = mockMvc.perform(get("/api/v1/depts/options")
                .header("Authorization", token(userId, "wang.fang"))).andReturn().getResponse();
        Map<String, Object> body = JsonUtils.parseMap(response.getContentAsString());
        assertEquals(0, code(body), "部门选项接口应成功：" + body);
        return list(body);
    }

    private Long insertDept(String deptCode, String deptName, Integer status) {
        SysDept dept = new SysDept();
        dept.setParentId(Long.valueOf(1L));
        dept.setDeptCode(deptCode);
        dept.setDeptName(deptName);
        dept.setSortNo(Integer.valueOf(90));
        dept.setStatus(status);
        sysDeptMapper.insert(dept);
        assertNotNull(dept.getId(), "插入后必须回填 id");
        return dept.getId();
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
