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
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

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
 * 部门维护（POST / PUT / DELETE /api/v1/depts）契约测试。
 *
 * <p>回归点：DeptController 原先只有 GET /tree 与 GET /options，没有增删改，界面上无法维护组织架构。
 * 本用例钉住接口契约（真实 Spring 上下文 + 真实 H2 + 真实鉴权拦截器，全部走 HTTP）：</p>
 * 1) 新增成功：返回 data.id（字符串），树上能看到该节点，且 remark / leaderName 回显；
 * 2) 编码重复 → 40900；
 * 3) 上级部门不存在 → 40001；负责人不存在 → 40001；
 * 4) 把自己挂到自己的子孙下 → 40001（成环拦截）；
 * 5) 删除有子部门 → 40900（msg 说明原因）；
 * 6) 删除有在职用户 → 40900（msg 说明原因）；
 * 7) 编辑时把编码改成已存在的编码 → 40900；
 * 8) 编辑成功：改名 / 改编码 / 换负责人 / 改备注生效，返回 data=null；
 * 9) 删除成功：逻辑删除后树上不再出现，返回 data=null；
 * 10) 无 system:dept:edit 的普通员工调用 → 40300（权限没有被放宽）。
 *
 * <p>权限说明：种子菜单里只有 system:dept:list（菜单 19），没有 system:dept:edit，
 * 因此现网只有 ADMIN（perms 为 "*" 通配）能调用这三个接口；用例 10 固化了这一现状。</p>
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:ac_dept_crud_test;MODE=MySQL;DATABASE_TO_UPPER=FALSE;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver"
})
@AutoConfigureMockMvc
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class DeptCrudApiTest {

    private static final long ADMIN = 1001L;
    private static final long WANG_FANG = 1004L;

    /** 新增出来的部门 id，供后续编辑/删除用例复用。 */
    private static String createdDeptId;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private TokenService tokenService;

    /** 新增成功：data.id 为字符串；树上可见，parentId / deptCode / remark / leaderName 正确回显。 */
    @Test
    @Order(1)
    void createSuccess() throws Exception {
        Map<String, Object> req = deptBody("测试部", "TEST_DEPT", "1", "1002", 9, 1, "验收备注");
        Map<String, Object> resp = call(post("/api/v1/depts"), req, ADMIN, "admin");
        assertEquals(0, code(resp), "新增部门应成功：" + resp);
        Object id = data(resp).get("id");
        assertNotNull(id, "必须返回新部门 id：" + resp);
        assertTrue(id instanceof String, "id 必须序列化为字符串（雪花 id 超出 JS 安全整数）：" + id);
        createdDeptId = String.valueOf(id);

        Map<String, Object> node = findNode(tree(ADMIN, null), "测试部");
        assertNotNull(node, "部门树里必须能看到新增的测试部：" + tree(ADMIN, null));
        assertEquals("1", String.valueOf(node.get("parentId")), "parentId 必须是 1");
        assertEquals("TEST_DEPT", node.get("deptCode"));
        assertEquals("验收备注", node.get("remark"), "tree 必须回显 remark（前端编辑回显用）");
        assertEquals("张雷", node.get("leaderName"), "leaderName 应按 leaderId 解析");
        assertEquals(9, ((Number) node.get("sortNo")).intValue());
    }

    /** 部门编码重复：40900（唯一键只约束 dept_code，因此已逻辑删除的行同样占位）。 */
    @Test
    @Order(2)
    void createDuplicateCodeReturns40900() throws Exception {
        Map<String, Object> req = deptBody("重复编码部门", "TECH", "1", null, 0, 1, null);
        Map<String, Object> resp = call(post("/api/v1/depts"), req, ADMIN, "admin");
        assertEquals(40900, code(resp), "编码重复必须 40900：" + resp);
        assertTrue(msg(resp).contains("部门编码已存在"), "msg 必须说明原因：" + resp);
    }

    /** 上级部门不存在：40001。 */
    @Test
    @Order(3)
    void createWithUnknownParentReturns40001() throws Exception {
        Map<String, Object> req = deptBody("孤儿部门", "ORPHAN", "999999", null, 0, 1, null);
        Map<String, Object> resp = call(post("/api/v1/depts"), req, ADMIN, "admin");
        assertEquals(40001, code(resp), "上级部门不存在必须 40001：" + resp);
        assertTrue(msg(resp).contains("上级部门"), "msg 必须说明原因：" + resp);
    }

    /** 负责人必须是启用用户：不存在 → 40001。 */
    @Test
    @Order(4)
    void createWithUnknownLeaderReturns40001() throws Exception {
        Map<String, Object> req = deptBody("负责人非法部门", "BAD_LEADER", "1", "999999", 0, 1, null);
        Map<String, Object> resp = call(post("/api/v1/depts"), req, ADMIN, "admin");
        assertEquals(40001, code(resp), "负责人不存在必须 40001：" + resp);
        assertTrue(msg(resp).contains("负责人"), "msg 必须说明原因：" + resp);
    }

    /** 成环：集团总部(1) 挂到自己的子部门 技术部(2) 下 → 40001；挂到自己 → 40001。 */
    @Test
    @Order(5)
    void updateToOwnDescendantReturns40001() throws Exception {
        Map<String, Object> req = deptBody("集团总部", "HQ", "2", null, 1, 1, null);
        Map<String, Object> resp = call(put("/api/v1/depts/1"), req, ADMIN, "admin");
        assertEquals(40001, code(resp), "不能把部门挂到自己的子孙下：" + resp);
        assertTrue(msg(resp).contains("子孙部门"), "msg 必须说明原因：" + resp);

        Map<String, Object> selfReq = deptBody("技术部", "TECH", "2", null, 2, 1, null);
        Map<String, Object> selfResp = call(put("/api/v1/depts/2"), selfReq, ADMIN, "admin");
        assertEquals(40001, code(selfResp), "上级部门不能是自己：" + selfResp);
    }

    /** 删除有子部门：集团总部(1) 下有 2/3 → 40900 并说明原因。 */
    @Test
    @Order(6)
    void deleteWithChildrenReturns40900() throws Exception {
        Map<String, Object> resp = call(delete("/api/v1/depts/1"), null, ADMIN, "admin");
        assertEquals(40900, code(resp), "有子部门必须拒绝删除：" + resp);
        assertTrue(msg(resp).contains("子部门"), "msg 必须说明原因：" + resp);
    }

    /** 删除有在职用户：技术部(2) 下有 zhang.lei / wang.fang（status=1）→ 40900 并说明原因。 */
    @Test
    @Order(7)
    void deleteWithActiveUsersReturns40900() throws Exception {
        Map<String, Object> resp = call(delete("/api/v1/depts/2"), null, ADMIN, "admin");
        assertEquals(40900, code(resp), "有在职用户必须拒绝删除：" + resp);
        assertTrue(msg(resp).contains("在职用户"), "msg 必须说明原因：" + resp);
    }

    /** 编辑时改成一个已存在的编码：40900。 */
    @Test
    @Order(8)
    void updateToDuplicateCodeReturns40900() throws Exception {
        Map<String, Object> req = deptBody("测试部", "HR", "1", null, 9, 1, null);
        Map<String, Object> resp = call(put("/api/v1/depts/" + createdDeptId), req, ADMIN, "admin");
        assertEquals(40900, code(resp), "编码改成已存在的值必须 40900：" + resp);
    }

    /** 编辑成功：返回 data=null；改名 / 改编码 / 换负责人 / 改备注生效，parentId 不传则不改。 */
    @Test
    @Order(9)
    void updateSuccess() throws Exception {
        Map<String, Object> req = deptBody("测试部（改名）", "TEST_DEPT_2", null, "1003", null, null, "改后备注");
        Map<String, Object> resp = call(put("/api/v1/depts/" + createdDeptId), req, ADMIN, "admin");
        assertEquals(0, code(resp), "编辑部门应成功：" + resp);
        assertNull(resp.get("data"), "编辑接口 data 必须为 null：" + resp);

        Map<String, Object> node = findNode(tree(ADMIN, null), "测试部（改名）");
        assertNotNull(node, "改名后树上应出现新名称：" + tree(ADMIN, null));
        assertEquals("TEST_DEPT_2", node.get("deptCode"));
        assertEquals("1", String.valueOf(node.get("parentId")), "parentId 不传 = 不改，仍是 1");
        assertEquals("李娜", node.get("leaderName"), "负责人应改为 1003 李娜");
        assertEquals("改后备注", node.get("remark"));
    }

    /** 删除成功：逻辑删除后树上不再出现，返回 data=null。 */
    @Test
    @Order(10)
    void deleteSuccess() throws Exception {
        Map<String, Object> resp = call(delete("/api/v1/depts/" + createdDeptId), null, ADMIN, "admin");
        assertEquals(0, code(resp), "无子部门、无在职用户的部门应可删除：" + resp);
        assertNull(resp.get("data"), "删除接口 data 必须为 null：" + resp);
        assertNull(findNode(tree(ADMIN, null), "测试部（改名）"), "逻辑删除后树上不得再出现该部门");
    }

    /** 普通员工（无 system:dept:edit）调用 → 40300：权限没有被顺手放宽。 */
    @Test
    @Order(11)
    void employeeCannotCreateDept() throws Exception {
        Map<String, Object> req = deptBody("越权部门", "FORBIDDEN_DEPT", "1", null, 0, 1, null);
        Map<String, Object> resp = call(post("/api/v1/depts"), req, WANG_FANG, "wang.fang");
        assertEquals(40300, code(resp), "普通员工新增部门必须 40300：" + resp);
    }

    // ==================== 测试辅助 ====================

    /** 只放非 null 字段：用在「不传=不改」语义的编辑用例上。 */
    private Map<String, Object> deptBody(String deptName, String deptCode, String parentId, String leaderId,
                                         Integer sortNo, Integer status, String remark) {
        Map<String, Object> body = new LinkedHashMap<String, Object>();
        body.put("deptName", deptName);
        body.put("deptCode", deptCode);
        if (parentId != null) {
            body.put("parentId", parentId);
        }
        if (leaderId != null) {
            body.put("leaderId", leaderId);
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

    private Map<String, Object> call(MockHttpServletRequestBuilder builder, Map<String, Object> body,
                                     long userId, String username) throws Exception {
        builder.header("Authorization", token(userId, username));
        if (body != null) {
            builder.contentType(MediaType.APPLICATION_JSON).content(JsonUtils.toJson(body));
        }
        MockHttpServletResponse response = mockMvc.perform(builder).andReturn().getResponse();
        assertEquals(200, response.getStatus(), "统一 HTTP 200 + body.code：" + response.getContentAsString());
        return JsonUtils.parseMap(response.getContentAsString());
    }

    private List<Map<String, Object>> tree(long userId, Integer status) throws Exception {
        MockHttpServletRequestBuilder builder = get("/api/v1/depts/tree");
        if (status != null) {
            builder.param("status", String.valueOf(status));
        }
        Map<String, Object> resp = call(builder, null, userId, userId == ADMIN ? "admin" : "wang.fang");
        assertEquals(0, code(resp), "部门树应成功：" + resp);
        return list(resp);
    }

    /** 深度优先查找节点（含 children 嵌套）。 */
    @SuppressWarnings("unchecked")
    private Map<String, Object> findNode(List<Map<String, Object>> nodes, String deptName) {
        for (Map<String, Object> node : nodes) {
            if (deptName.equals(node.get("deptName"))) {
                return node;
            }
            Object children = node.get("children");
            if (children instanceof List) {
                Map<String, Object> found = findNode((List<Map<String, Object>>) children, deptName);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private String token(long userId, String username) {
        return "Bearer " + tokenService.issue(Long.valueOf(userId), username);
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
