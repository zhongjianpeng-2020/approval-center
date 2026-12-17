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

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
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
 * 版本策略契约测试（FR-FLOW-05 / 需求 4.3.1、4.4.5）：
 * 1) 流程发布两次后版本列表两条、current 标记正确、详情正确；
 * 2) 流程版本对比：节点 ADDED / CHANGED、连线 ADDED / REMOVED、元数据变化，相同版本返回空数组；
 * 3) 流程回滚：覆盖 nodeJson/flowName/category/formCode/remark、status=0、version_no 不变，可再次发布；当前已发布版本 40001、不存在 40400；
 * 4) 表单发布两次版本列表/详情、字段与元数据 compare、回滚与再次发布；
 * 5) 在途实例 v1 锁定：实例 A 按 v1（无 n_hr）同意后直接结束；发布 v2 后新实例 B 同意进入 n_hr 由李娜审批；
 * 6) 版本缺失回退：删除实例对应版本快照后，仍能按 flow_model 当前 node_json 继续流转（不 500）。
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:ac_version_api_test;MODE=MySQL;DATABASE_TO_UPPER=FALSE;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver"
})
@AutoConfigureMockMvc
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class FlowVersionApiTest {

    private static final long ADMIN = 1001L;
    private static final long ZHANG_LEI = 1002L;
    private static final long LI_NA = 1003L;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private TokenService tokenService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private static String flowId;
    private static String flowCode;
    private static String flowDslV1;
    private static String flowDslV2;
    private static String formId;
    private static String formCode;
    private static String formSchema1;
    private static String formSchema2;

    // ==================== 流程版本 ====================

    /** 发布两次 → /versions 两条（v3、v2），current 标记正确；详情字段逐一核对，不存在 40400。 */
    @Test
    @Order(1)
    void flowPublishTwiceListsVersionsAndDetail() throws Exception {
        flowCode = "ver_flow_" + System.nanoTime();
        flowDslV1 = flowDsl(flowCode, "管理员审批", false);
        flowDslV2 = flowDsl(flowCode, "管理员审批", true);
        flowId = createFlow(flowCode, "版本流程", "人事", "leave_form", flowDslV1, "r1");
        assertEquals(0, code(publishFlow(flowId)), "第一次发布应成功");
        assertEquals(0, code(updateFlow(flowId, "版本流程V2", "人事", "leave_form", flowDslV2, "r2")));
        assertEquals(0, code(publishFlow(flowId)), "第二次发布应成功");

        Map<String, Object> resp = getJson("/api/v1/flows/" + flowId + "/versions", ADMIN);
        assertEquals(0, code(resp), "版本列表应成功：" + resp);
        List<Map<String, Object>> list = dataList(resp);
        assertEquals(2, list.size(), "发布两次应有两份版本快照（v2、v3）");
        assertEquals(3, intVal(list.get(0), "versionNo"), "按 versionNo 倒序");
        assertEquals(2, intVal(list.get(1), "versionNo"));
        assertEquals(Boolean.TRUE, list.get(0).get("current"), "当前版本（version_no=3）current=true");
        assertEquals(Boolean.FALSE, list.get(1).get("current"));
        assertEquals("版本流程V2", list.get(0).get("flowName"));
        assertEquals("版本流程", list.get(1).get("flowName"));
        assertEquals("r2", list.get(0).get("remark"));
        assertEquals("leave_form", list.get(0).get("formCode"));
        assertEquals("1001", list.get(0).get("publishedBy"), "publishedBy 必须是字符串 1001");
        assertEquals("系统管理员", list.get(0).get("publishedByName"));
        assertNotNull(list.get(0).get("publishTime"));
        assertEquals("r1", list.get(1).get("remark"));

        Map<String, Object> detail = dataMap(getJson("/api/v1/flows/" + flowId + "/versions/3", ADMIN));
        assertEquals(3, intVal(detail, "versionNo"));
        assertEquals("版本流程V2", detail.get("flowName"));
        assertEquals("人事", detail.get("category"));
        assertEquals("leave_form", detail.get("formCode"));
        assertEquals(flowDslV2, detail.get("nodeJson"), "详情 nodeJson 必须与发布时一致");
        assertEquals("r2", detail.get("remark"));
        assertEquals("1001", detail.get("publishedBy"));
        assertEquals("系统管理员", detail.get("publishedByName"));
        assertNotNull(detail.get("publishTime"));

        assertEquals(40400, code(getJson("/api/v1/flows/" + flowId + "/versions/99", ADMIN)), "不存在的版本必须 40400");
        assertEquals(40400, code(getJson("/api/v1/flows/99999999/versions", ADMIN)), "不存在的流程必须 40400");
    }

    /** 对比 v2→v3：新增节点 n_hr、连线增删、元数据变化；相同版本返回空数组；不存在版本 40400。 */
    @Test
    @Order(2)
    void flowCompareDetectsNodeEdgeAndMetaChanges() throws Exception {
        Map<String, Object> resp = getJson("/api/v1/flows/" + flowId + "/versions/compare?from=2&to=3", ADMIN);
        assertEquals(0, code(resp), "版本对比应成功：" + resp);
        Map<String, Object> data = dataMap(resp);
        assertEquals(2, intVal(data, "fromVersion"));
        assertEquals(3, intVal(data, "toVersion"));

        List<Map<String, Object>> nodeChanges = listOf(data.get("nodeChanges"));
        assertEquals(1, nodeChanges.size(), "只新增了 n_hr 节点：" + nodeChanges);
        Map<String, Object> addedNode = nodeChanges.get(0);
        assertEquals("ADDED", addedNode.get("changeType"));
        assertEquals("n_hr", addedNode.get("nodeCode"));
        assertEquals("人事审批", addedNode.get("nodeName"));
        Map<String, Object> nodeFields = fieldsOf(addedNode);
        assertTrue(nodeFields.containsKey("nodeType"), "ADDED 节点应带全部字段：" + nodeFields);
        assertEquals("approval", fieldTo(nodeFields, "nodeType"));
        assertNull(fieldFrom(nodeFields, "nodeType"));
        assertEquals("ANY", fieldTo(nodeFields, "signMode"));
        assertEquals("{\"ruleType\":\"USER\",\"values\":[\"1003\"]}", fieldTo(nodeFields, "approverRule"),
                "approverRule 对象用 JSON 字符串展示");

        List<Map<String, Object>> edgeChanges = listOf(data.get("edgeChanges"));
        Map<String, Map<String, Object>> edgesByKey = new LinkedHashMap<String, Map<String, Object>>();
        for (Map<String, Object> edge : edgeChanges) {
            edgesByKey.put(edge.get("from") + "->" + edge.get("to"), edge);
        }
        assertEquals(3, edgeChanges.size(), "连线变化：删 n_admin->n_end、增 n_admin->n_hr、增 n_hr->n_end：" + edgeChanges);
        assertEquals("ADDED", edgesByKey.get("n_admin->n_hr").get("changeType"));
        assertEquals("normal", edgesByKey.get("n_admin->n_hr").get("edgeType"));
        assertNull(edgesByKey.get("n_admin->n_hr").get("fromEdgeType"));
        assertEquals("normal", edgesByKey.get("n_admin->n_hr").get("toEdgeType"));
        assertEquals("ADDED", edgesByKey.get("n_hr->n_end").get("changeType"));
        assertEquals("REMOVED", edgesByKey.get("n_admin->n_end").get("changeType"));
        assertEquals("normal", edgesByKey.get("n_admin->n_end").get("fromEdgeType"));
        assertNull(edgesByKey.get("n_admin->n_end").get("toEdgeType"));
        assertEquals("normal", fieldFrom(fieldsOf(edgesByKey.get("n_admin->n_end")), "edgeType"),
                "REMOVED 连线 fields 应把 edgeType 置为 from");

        Map<String, Object> other = fieldsByField(listOf(data.get("otherChanges")));
        assertEquals("版本流程", fieldFrom(other, "flowName"));
        assertEquals("版本流程V2", fieldTo(other, "flowName"));
        assertEquals("r1", fieldFrom(other, "remark"));
        assertEquals("r2", fieldTo(other, "remark"));
        assertFalse(other.containsKey("category"), "category 未变不应出现在 otherChanges");
        assertFalse(other.containsKey("formCode"), "formCode 未变不应出现在 otherChanges");

        Map<String, Object> same = dataMap(getJson("/api/v1/flows/" + flowId + "/versions/compare?from=3&to=3", ADMIN));
        assertTrue(listOf(same.get("nodeChanges")).isEmpty(), "相同版本 nodeChanges 为空");
        assertTrue(listOf(same.get("edgeChanges")).isEmpty(), "相同版本 edgeChanges 为空");
        assertTrue(listOf(same.get("otherChanges")).isEmpty(), "相同版本 otherChanges 为空");

        assertEquals(40400, code(getJson("/api/v1/flows/" + flowId + "/versions/compare?from=2&to=99", ADMIN)),
                "对比不存在版本必须 40400");
    }

    /** 节点 CHANGED 对比、回滚为草稿并恢复 v2 内容、可再次发布成新版本、当前已发布版本 40001。 */
    @Test
    @Order(3)
    void flowChangedNodeRollbackAndRepublish() throws Exception {
        String flowDslV3 = flowDsl(flowCode, "管理员终审", true);
        assertEquals(0, code(updateFlow(flowId, "版本流程V2", "人事", "leave_form", flowDslV3, "r3")));
        assertEquals(0, code(publishFlow(flowId)), "第三次发布（v4）应成功");

        Map<String, Object> data = dataMap(getJson("/api/v1/flows/" + flowId + "/versions/compare?from=3&to=4", ADMIN));
        List<Map<String, Object>> nodeChanges = listOf(data.get("nodeChanges"));
        assertEquals(1, nodeChanges.size(), "只改了 n_admin 的 nodeName：" + nodeChanges);
        Map<String, Object> changed = nodeChanges.get(0);
        assertEquals("CHANGED", changed.get("changeType"));
        assertEquals("n_admin", changed.get("nodeCode"));
        assertEquals("管理员终审", changed.get("nodeName"));
        Map<String, Object> fields = fieldsOf(changed);
        assertEquals("管理员审批", fieldFrom(fields, "nodeName"));
        assertEquals("管理员终审", fieldTo(fields, "nodeName"));
        assertFalse(fields.containsKey("nodeType"), "未变字段不应出现");
        assertTrue(listOf(data.get("edgeChanges")).isEmpty(), "仅改节点名，连线无变化");
        Map<String, Object> other = fieldsByField(listOf(data.get("otherChanges")));
        assertEquals("r2", fieldFrom(other, "remark"));
        assertEquals("r3", fieldTo(other, "remark"));

        // 回滚到 v2（当前 version_no=4），应覆盖为 v2 快照内容、status=0、version_no 保持 4
        Map<String, Object> rollback = postJson("/api/v1/flows/" + flowId + "/versions/2/rollback", ADMIN, null);
        assertEquals(0, code(rollback), "回滚应成功：" + rollback);
        assertNull(rollback.get("data"));
        Map<String, Object> model = dataMap(getJson("/api/v1/flows/" + flowId, ADMIN));
        assertEquals(0, intVal(model, "status"), "回滚后必须为草稿 status=0");
        assertEquals(4, intVal(model, "versionNo"), "回滚不改变 version_no");
        assertEquals(flowDslV1, model.get("nodeJson"), "nodeJson 必须回到 v2 快照（当时定义即 v1 DSL）");
        assertEquals("版本流程", model.get("flowName"));
        assertEquals("r1", model.get("remark"));
        assertEquals("人事", model.get("category"));
        assertEquals("leave_form", model.get("formCode"));
        List<Map<String, Object>> versionsAfterRollback = dataList(getJson("/api/v1/flows/" + flowId + "/versions", ADMIN));
        assertEquals(3, versionsAfterRollback.size(), "回滚只增不删，快照仍有 v2/v3/v4");
        assertEquals(4, intVal(versionsAfterRollback.get(0), "versionNo"));
        assertEquals(Boolean.TRUE, versionsAfterRollback.get(0).get("current"),
                "current 严格按 versionNo == flow_model.version_no 计算");

        // 再次发布 → v5，快照内容为回滚后的 v1 DSL
        assertEquals(0, code(publishFlow(flowId)), "回滚后可再次发布");
        Map<String, Object> model2 = dataMap(getJson("/api/v1/flows/" + flowId, ADMIN));
        assertEquals(1, intVal(model2, "status"));
        assertEquals(5, intVal(model2, "versionNo"));
        assertEquals(flowDslV1, model2.get("nodeJson"));
        List<Map<String, Object>> versions = dataList(getJson("/api/v1/flows/" + flowId + "/versions", ADMIN));
        assertEquals(4, versions.size(), "回滚后再发布生成 v5（v2/v3/v4/v5）");
        assertEquals(5, intVal(versions.get(0), "versionNo"));
        assertEquals(Boolean.TRUE, versions.get(0).get("current"));
        Map<String, Object> v5 = dataMap(getJson("/api/v1/flows/" + flowId + "/versions/5", ADMIN));
        assertEquals(flowDslV1, v5.get("nodeJson"));
        assertEquals("版本流程", v5.get("flowName"));

        Map<String, Object> already = postJson("/api/v1/flows/" + flowId + "/versions/5/rollback", ADMIN, null);
        assertEquals(40001, code(already), "回滚到当前已发布版本应 40001：" + already);
        assertEquals("当前已是该版本", already.get("msg"));
        assertEquals(40400, code(postJson("/api/v1/flows/" + flowId + "/versions/99/rollback", ADMIN, null)),
                "回滚不存在版本应 40400");
    }

    // ==================== 表单版本 ====================

    /** 表单发布两次 → 版本列表/详情正确；compare 字段与元数据；回滚后可再次发布。 */
    @Test
    @Order(4)
    void formPublishTwiceListsVersionsAndDetail() throws Exception {
        formCode = "ver_form_" + System.nanoTime();
        formSchema1 = formSchema("姓名", 10, false);
        formSchema2 = formSchema("姓名（新）", 20, true);
        formId = createForm(formCode, "版本表单", formSchema1, "fr1");
        assertEquals(0, code(publishForm(formId)), "表单第一次发布应成功");
        assertEquals(0, code(updateForm(formId, "版本表单V2", formSchema2, "fr2")));
        assertEquals(0, code(publishForm(formId)), "表单第二次发布应成功");

        Map<String, Object> listResp = getJson("/api/v1/forms/" + formId + "/versions", ADMIN);
        assertEquals(0, code(listResp), "表单版本列表应成功：" + listResp);
        List<Map<String, Object>> list = dataList(listResp);
        assertEquals(2, list.size());
        assertEquals(3, intVal(list.get(0), "versionNo"));
        assertEquals(2, intVal(list.get(1), "versionNo"));
        assertEquals(Boolean.TRUE, list.get(0).get("current"));
        assertEquals(Boolean.FALSE, list.get(1).get("current"));
        assertEquals("版本表单V2", list.get(0).get("formName"));
        assertEquals("版本表单", list.get(1).get("formName"));
        assertEquals("fr2", list.get(0).get("remark"));
        assertEquals("系统管理员", list.get(0).get("publishedByName"));
        assertNotNull(list.get(0).get("publishTime"));

        Map<String, Object> detail = dataMap(getJson("/api/v1/forms/" + formId + "/versions/3", ADMIN));
        assertEquals(3, intVal(detail, "versionNo"));
        assertEquals("版本表单V2", detail.get("formName"));
        assertEquals(formSchema2, detail.get("schemaJson"));
        assertEquals("fr2", detail.get("remark"));
        assertEquals("系统管理员", detail.get("publishedByName"));
        assertNotNull(detail.get("publishTime"));
        assertEquals(40400, code(getJson("/api/v1/forms/" + formId + "/versions/99", ADMIN)));
    }

    @Test
    @Order(5)
    void formCompareAndRollbackAndRepublish() throws Exception {
        Map<String, Object> resp = getJson("/api/v1/forms/" + formId + "/versions/compare?from=2&to=3", ADMIN);
        assertEquals(0, code(resp), "表单版本对比应成功：" + resp);
        Map<String, Object> data = dataMap(resp);
        assertEquals(2, intVal(data, "fromVersion"));
        assertEquals(3, intVal(data, "toVersion"));

        List<Map<String, Object>> fieldChanges = listOf(data.get("fieldChanges"));
        Map<String, Map<String, Object>> byKey = new LinkedHashMap<String, Map<String, Object>>();
        for (Map<String, Object> change : fieldChanges) {
            byKey.put(String.valueOf(change.get("fieldKey")), change);
        }
        assertEquals(3, fieldChanges.size(), "f_name/f_days CHANGED，f_reason ADDED：" + fieldChanges);
        Map<String, Object> nameChange = byKey.get("f_name");
        assertEquals("CHANGED", nameChange.get("changeType"));
        assertEquals("姓名（新）", nameChange.get("label"));
        assertEquals("姓名", fieldFrom(fieldsOf(nameChange), "label"));
        assertEquals("姓名（新）", fieldTo(fieldsOf(nameChange), "label"));
        Map<String, Object> daysChange = byKey.get("f_days");
        assertEquals("CHANGED", daysChange.get("changeType"));
        assertTrue(fieldFrom(fieldsOf(daysChange), "rules").contains("\"max\":10"), "rules 用 JSON 字符串展示");
        assertTrue(fieldTo(fieldsOf(daysChange), "rules").contains("\"max\":20"));
        Map<String, Object> added = byKey.get("f_reason");
        assertEquals("ADDED", added.get("changeType"));
        assertEquals("事由", added.get("label"));
        assertEquals("textarea", fieldTo(fieldsOf(added), "widget"));
        assertNull(fieldFrom(fieldsOf(added), "widget"));

        Map<String, Object> meta = fieldsByField(listOf(data.get("metaChanges")));
        assertEquals("版本表单", fieldFrom(meta, "formName"));
        assertEquals("版本表单V2", fieldTo(meta, "formName"));
        assertEquals("fr1", fieldFrom(meta, "remark"));
        assertEquals("fr2", fieldTo(meta, "remark"));

        Map<String, Object> same = dataMap(getJson("/api/v1/forms/" + formId + "/versions/compare?from=3&to=3", ADMIN));
        assertTrue(listOf(same.get("fieldChanges")).isEmpty(), "相同表单版本 fieldChanges 为空");
        assertTrue(listOf(same.get("metaChanges")).isEmpty(), "相同表单版本 metaChanges 为空");
        assertEquals(40400, code(getJson("/api/v1/forms/" + formId + "/versions/compare?from=2&to=99", ADMIN)));

        // 回滚到 v2：schemaJson/formName/remark 回到 v2，status=0，version_no 保持 3
        Map<String, Object> rollback = postJson("/api/v1/forms/" + formId + "/versions/2/rollback", ADMIN, null);
        assertEquals(0, code(rollback), "表单回滚应成功：" + rollback);
        Map<String, Object> def = dataMap(getJson("/api/v1/forms/" + formId, ADMIN));
        assertEquals(0, intVal(def, "status"), "表单回滚后为草稿");
        assertEquals(3, intVal(def, "versionNo"));
        assertEquals("版本表单", def.get("formName"));
        assertEquals("fr1", def.get("remark"));
        assertEquals(formSchema1, def.get("schemaJson"));

        assertEquals(0, code(publishForm(formId)), "表单回滚后可再次发布");
        Map<String, Object> def2 = dataMap(getJson("/api/v1/forms/" + formId, ADMIN));
        assertEquals(1, intVal(def2, "status"));
        assertEquals(4, intVal(def2, "versionNo"));
        assertEquals(formSchema1, def2.get("schemaJson"));
        List<Map<String, Object>> versions = dataList(getJson("/api/v1/forms/" + formId + "/versions", ADMIN));
        assertEquals(3, versions.size(), "v2/v3/v4 三份快照");
        assertEquals(4, intVal(versions.get(0), "versionNo"));
        assertEquals(Boolean.TRUE, versions.get(0).get("current"));

        Map<String, Object> already = postJson("/api/v1/forms/" + formId + "/versions/4/rollback", ADMIN, null);
        assertEquals(40001, code(already), "表单回滚到当前已发布版本应 40001：" + already);
        assertEquals("当前已是该版本", already.get("msg"));
        assertEquals(40400, code(postJson("/api/v1/forms/" + formId + "/versions/99/rollback", ADMIN, null)));
    }

    // ==================== 在途实例版本锁定 ====================

    /**
     * 发布 v1（start→approval(admin)→end）→ 发起 A → 发布 v2（start→approval(admin)→approval(li.na)→end）：
     * A 的审批人同意后应直接结束（v1）；新发起 B 同意后进入 n_hr 等李娜审批（v2）。
     */
    @Test
    @Order(6)
    void inFlightInstanceStaysOnV1WhileNewInstanceUsesV2() throws Exception {
        String lockCode = "ver_lock_" + System.nanoTime();
        String dsl1 = flowDsl(lockCode, "管理员审批", false);
        String dsl2 = flowDsl(lockCode, "管理员审批", true);
        String lockFlowId = createFlow(lockCode, "在途版本锁", "人事", "leave_form", dsl1, "lock-v1");
        assertEquals(0, code(publishFlow(lockFlowId)), "v1 发布（version_no=2）应成功");
        assertEquals(2, intVal(dataMap(getJson("/api/v1/flows/" + lockFlowId, ADMIN)), "versionNo"));

        String titleA = "在途锁A-" + System.nanoTime();
        String instA = submitLeave(lockCode, titleA, 2);
        Map<String, Object> instanceA = instanceOf(getJson("/api/v1/instances/" + instA, ZHANG_LEI));
        assertEquals(2, intVal(instanceA, "flowVersion"), "实例 A 记录发布时的版本 2");
        assertEquals("n_admin", instanceA.get("currentNodeCode"));

        // 修改定义为 v2 并发布（version_no=3）
        assertEquals(0, code(updateFlow(lockFlowId, "在途版本锁", "人事", "leave_form", dsl2, "lock-v2")));
        assertEquals(0, code(publishFlow(lockFlowId)), "v2 发布（version_no=3）应成功");
        Map<String, Object> lockModel = dataMap(getJson("/api/v1/flows/" + lockFlowId, ADMIN));
        assertEquals(3, intVal(lockModel, "versionNo"));
        assertEquals(dsl2, lockModel.get("nodeJson"));
        List<Map<String, Object>> lockVersions = dataList(getJson("/api/v1/flows/" + lockFlowId + "/versions", ADMIN));
        assertEquals(2, lockVersions.size());
        assertEquals(3, intVal(lockVersions.get(0), "versionNo"));
        assertEquals(Boolean.TRUE, lockVersions.get(0).get("current"));
        assertEquals(2, intVal(lockVersions.get(1), "versionNo"));

        // 实例 A 仍按 v1：admin 同意后直接结束，不产生 n_hr 任务
        String taskA = onlyTodoTaskId(ADMIN, titleA);
        Map<String, Object> approveA = postJson("/api/v1/tasks/" + taskA + "/approve", ADMIN, "{\"opinion\":\"同意\"}");
        assertEquals(0, code(approveA), "实例 A 审批应成功：" + approveA);
        assertEquals(2, intVal(dataMap(approveA), "instanceStatus"), "按 v1 应直接结束（instanceStatus=2）");
        assertEquals("n_end", dataMap(approveA).get("currentNodeCode"), "按 v1 结束节点应为 n_end");
        assertEquals(0L, todoTotal(LI_NA, titleA), "v1 不应给李娜生成待办");
        Map<String, Object> instanceAAfter = instanceOf(getJson("/api/v1/instances/" + instA, ZHANG_LEI));
        assertEquals(2, intVal(instanceAAfter, "status"));
        assertEquals(2, intVal(instanceAAfter, "flowVersion"));

        // 新实例 B 使用 v2：admin 同意后进入 n_hr 等李娜审批
        String titleB = "在途锁B-" + System.nanoTime();
        String instB = submitLeave(lockCode, titleB, 2);
        Map<String, Object> instanceB = instanceOf(getJson("/api/v1/instances/" + instB, ZHANG_LEI));
        assertEquals(3, intVal(instanceB, "flowVersion"), "实例 B 记录发布时的版本 3");
        assertEquals("n_admin", instanceB.get("currentNodeCode"));
        String taskB = onlyTodoTaskId(ADMIN, titleB);
        Map<String, Object> approveB = postJson("/api/v1/tasks/" + taskB + "/approve", ADMIN, "{\"opinion\":\"同意\"}");
        assertEquals(0, code(approveB), "实例 B 首次审批应成功：" + approveB);
        assertEquals(1, intVal(dataMap(approveB), "instanceStatus"), "按 v2 应继续审批");
        assertEquals("n_hr", dataMap(approveB).get("currentNodeCode"), "按 v2 应进入 n_hr");
        assertEquals(1L, todoTotal(LI_NA, titleB), "v2 应给李娜生成 1 条待办");
        String liTask = onlyTodoTaskId(LI_NA, titleB);
        Map<String, Object> approveLi = postJson("/api/v1/tasks/" + liTask + "/approve", LI_NA, "{\"opinion\":\"同意\"}");
        assertEquals(0, code(approveLi), "李娜审批应成功：" + approveLi);
        assertEquals(2, intVal(dataMap(approveLi), "instanceStatus"), "李娜同意后结束");
        assertEquals("n_end", dataMap(approveLi).get("currentNodeCode"));
        assertEquals(2, intVal(instanceOf(getJson("/api/v1/instances/" + instB, ZHANG_LEI)), "status"));
    }

    /**
     * 发布快照唯一键 (flow_code, version_no) 冲突：insert 抛异常，整个事务回滚——
     * version_no 不 +1、status 不变、不覆盖 node_json、不产生新快照。
     */
    @Test
    @Order(7)
    void publishSnapshotUniqueConflictRollsBackWholeTransaction() throws Exception {
        String code = "ver_conflict_" + System.nanoTime();
        String dsl = flowDsl(code, "管理员审批", false);
        String conflictFlowId = createFlow(code, "冲突流程", "人事", "leave_form", dsl, "c1");
        // 预置一条 version_no=2 的占位快照，使本次发布（version_no 1->2）的快照 insert 撞唯一键
        jdbcTemplate.update("INSERT INTO flow_model_version (id, flow_code, version_no, flow_name, category, "
                        + "form_code, node_json, remark, published_by, published_by_name, publish_time) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, CURRENT_TIMESTAMP)",
                Long.valueOf(System.nanoTime()), code, Integer.valueOf(2), "冲突流程", "人事",
                "leave_form", dsl, "c1", Long.valueOf(1001L), "系统管理员");
        Map<String, Object> publishResp = publishFlow(conflictFlowId);
        assertEquals(50000, code(publishResp), "唯一键冲突应作为异常回滚（全局异常处理返回 50000）：" + publishResp);
        Map<String, Object> model = dataMap(getJson("/api/v1/flows/" + conflictFlowId, ADMIN));
        assertEquals(1, intVal(model, "versionNo"), "冲突回滚后 version_no 必须保持 1（不能 +1）");
        assertEquals(0, intVal(model, "status"), "冲突回滚后 status 必须保持 0（草稿）");
        assertEquals(dsl, model.get("nodeJson"), "冲突回滚后 node_json 不变");
        List<Map<String, Object>> versions = dataList(getJson("/api/v1/flows/" + conflictFlowId + "/versions", ADMIN));
        assertEquals(1, versions.size(), "只应有预置的那条快照，发布事务没有留下新快照");
        assertEquals(2, intVal(versions.get(0), "versionNo"));
        assertEquals(Boolean.FALSE, versions.get(0).get("current"), "version_no 仍为 1，预置 v2 不是 current");
    }

    // ==================== 测试辅助 ====================

    private String flowDsl(String flowCode, String adminNodeName, boolean withHr) {
        List<Map<String, Object>> nodes = new ArrayList<Map<String, Object>>();
        nodes.add(node("n_start", "start", "开始"));
        Map<String, Object> admin = node("n_admin", "approval", adminNodeName);
        admin.put("approverRule", rule("USER", Collections.singletonList("1001")));
        admin.put("signMode", "ANY");
        admin.put("allowReturn", Boolean.TRUE);
        admin.put("dueHours", Integer.valueOf(24));
        nodes.add(admin);
        if (withHr) {
            Map<String, Object> hr = node("n_hr", "approval", "人事审批");
            hr.put("approverRule", rule("USER", Collections.singletonList("1003")));
            hr.put("signMode", "ANY");
            hr.put("allowReturn", Boolean.TRUE);
            hr.put("dueHours", Integer.valueOf(24));
            nodes.add(hr);
        }
        nodes.add(node("n_end", "end", "结束"));

        List<Map<String, Object>> edges = new ArrayList<Map<String, Object>>();
        edges.add(edge("normal", "n_start", "n_admin"));
        if (withHr) {
            edges.add(edge("normal", "n_admin", "n_hr"));
            edges.add(edge("normal", "n_hr", "n_end"));
        } else {
            edges.add(edge("normal", "n_admin", "n_end"));
        }
        Map<String, Object> dsl = new LinkedHashMap<String, Object>();
        dsl.put("flowCode", flowCode);
        dsl.put("startNode", "n_start");
        dsl.put("nodes", nodes);
        dsl.put("edges", edges);
        return JsonUtils.toJson(dsl);
    }

    private Map<String, Object> node(String code, String type, String name) {
        Map<String, Object> node = new LinkedHashMap<String, Object>();
        node.put("nodeCode", code);
        node.put("nodeType", type);
        node.put("nodeName", name);
        return node;
    }

    private Map<String, Object> rule(String ruleType, List<String> values) {
        Map<String, Object> rule = new LinkedHashMap<String, Object>();
        rule.put("ruleType", ruleType);
        rule.put("values", values);
        return rule;
    }

    private Map<String, Object> edge(String type, String from, String to) {
        Map<String, Object> edge = new LinkedHashMap<String, Object>();
        edge.put("edgeType", type);
        edge.put("from", from);
        edge.put("to", to);
        edge.put("priority", Integer.valueOf(1));
        edge.put("logic", "AND");
        edge.put("expressions", Collections.emptyList());
        return edge;
    }

    private String formSchema(String nameLabel, int maxDays, boolean withReason) {
        List<Map<String, Object>> fields = new ArrayList<Map<String, Object>>();
        Map<String, Object> name = new LinkedHashMap<String, Object>();
        name.put("fieldKey", "f_name");
        name.put("label", nameLabel);
        name.put("widget", "text");
        name.put("required", Boolean.TRUE);
        name.put("span", Integer.valueOf(12));
        Map<String, Object> nameRules = new LinkedHashMap<String, Object>();
        nameRules.put("maxLength", Integer.valueOf(50));
        name.put("rules", nameRules);
        fields.add(name);
        Map<String, Object> days = new LinkedHashMap<String, Object>();
        days.put("fieldKey", "f_days");
        days.put("label", "天数");
        days.put("widget", "number");
        days.put("required", Boolean.FALSE);
        days.put("span", Integer.valueOf(12));
        Map<String, Object> dayRules = new LinkedHashMap<String, Object>();
        dayRules.put("min", Integer.valueOf(0));
        dayRules.put("max", Integer.valueOf(maxDays));
        days.put("rules", dayRules);
        fields.add(days);
        if (withReason) {
            Map<String, Object> reason = new LinkedHashMap<String, Object>();
            reason.put("fieldKey", "f_reason");
            reason.put("label", "事由");
            reason.put("widget", "textarea");
            reason.put("required", Boolean.FALSE);
            reason.put("span", Integer.valueOf(24));
            Map<String, Object> reasonRules = new LinkedHashMap<String, Object>();
            reasonRules.put("maxLength", Integer.valueOf(200));
            reason.put("rules", reasonRules);
            fields.add(reason);
        }
        Map<String, Object> schema = new LinkedHashMap<String, Object>();
        schema.put("version", Integer.valueOf(1));
        schema.put("cols", Integer.valueOf(2));
        schema.put("fields", fields);
        return JsonUtils.toJson(schema);
    }

    private String createFlow(String flowCode, String flowName, String category, String formCode, String nodeJson, String remark)
            throws Exception {
        Map<String, Object> req = new LinkedHashMap<String, Object>();
        req.put("flowCode", flowCode);
        req.put("flowName", flowName);
        req.put("category", category);
        req.put("formCode", formCode);
        req.put("nodeJson", nodeJson);
        req.put("allowWithdraw", Integer.valueOf(1));
        req.put("remark", remark);
        Map<String, Object> resp = postJson("/api/v1/flows", ADMIN, JsonUtils.toJson(req));
        assertEquals(0, code(resp), "新增流程应成功：" + resp);
        return String.valueOf(dataMap(resp).get("id"));
    }

    private Map<String, Object> updateFlow(String id, String flowName, String category, String formCode, String nodeJson, String remark)
            throws Exception {
        Map<String, Object> req = new LinkedHashMap<String, Object>();
        req.put("flowName", flowName);
        req.put("category", category);
        req.put("formCode", formCode);
        req.put("nodeJson", nodeJson);
        req.put("remark", remark);
        return putJson("/api/v1/flows/" + id, ADMIN, JsonUtils.toJson(req));
    }

    private Map<String, Object> publishFlow(String id) throws Exception {
        return postJson("/api/v1/flows/" + id + "/publish", ADMIN, null);
    }

    private String createForm(String formCode, String formName, String schemaJson, String remark) throws Exception {
        Map<String, Object> req = new LinkedHashMap<String, Object>();
        req.put("formCode", formCode);
        req.put("formName", formName);
        req.put("schemaJson", schemaJson);
        req.put("remark", remark);
        Map<String, Object> resp = postJson("/api/v1/forms", ADMIN, JsonUtils.toJson(req));
        assertEquals(0, code(resp), "新增表单应成功：" + resp);
        return String.valueOf(dataMap(resp).get("id"));
    }

    private Map<String, Object> updateForm(String id, String formName, String schemaJson, String remark) throws Exception {
        Map<String, Object> req = new LinkedHashMap<String, Object>();
        req.put("formName", formName);
        req.put("schemaJson", schemaJson);
        req.put("remark", remark);
        return putJson("/api/v1/forms/" + id, ADMIN, JsonUtils.toJson(req));
    }

    private Map<String, Object> publishForm(String id) throws Exception {
        return postJson("/api/v1/forms/" + id + "/publish", ADMIN, null);
    }

    private String submitLeave(String flowCode, String title, int days) throws Exception {
        Map<String, Object> formData = new LinkedHashMap<String, Object>();
        formData.put("leaveType", "annual");
        formData.put("startDate", "2026-12-15");
        formData.put("endDate", "2026-12-16");
        formData.put("days", Integer.valueOf(days));
        formData.put("reason", "版本锁定契约用例");
        Map<String, Object> req = new LinkedHashMap<String, Object>();
        req.put("flowCode", flowCode);
        req.put("title", title);
        req.put("formData", formData);
        Map<String, Object> resp = postJson("/api/v1/instances", ZHANG_LEI, JsonUtils.toJson(req));
        assertEquals(0, code(resp), "发起应成功：" + resp);
        return String.valueOf(dataMap(resp).get("instanceId"));
    }

    private String onlyTodoTaskId(long userId, String title) throws Exception {
        Map<String, Object> resp = body(mockMvc.perform(get("/api/v1/tasks/todo")
                .param("keyword", title)
                .header("Authorization", token(userId))).andReturn());
        assertEquals(0, code(resp), "待办查询应成功：" + resp);
        List<Map<String, Object>> list = listOf(dataMap(resp).get("list"));
        assertEquals(1, list.size(), "该用户该单应恰好 1 条待办：" + list);
        return String.valueOf(list.get(0).get("taskId"));
    }

    private long todoTotal(long userId, String title) throws Exception {
        Map<String, Object> resp = body(mockMvc.perform(get("/api/v1/tasks/todo")
                .param("keyword", title)
                .header("Authorization", token(userId))).andReturn());
        assertEquals(0, code(resp), "待办查询应成功：" + resp);
        return ((Number) dataMap(resp).get("total")).longValue();
    }

    private Map<String, Object> getJson(String path, long userId) throws Exception {
        return body(mockMvc.perform(get(path).header("Authorization", token(userId))).andReturn());
    }

    private Map<String, Object> postJson(String path, long userId, String json) throws Exception {
        MockHttpServletRequestBuilder builder = post(path).header("Authorization", token(userId));
        if (json != null) {
            builder.contentType(MediaType.APPLICATION_JSON).content(json);
        }
        return body(mockMvc.perform(builder).andReturn());
    }

    private Map<String, Object> putJson(String path, long userId, String json) throws Exception {
        return body(mockMvc.perform(put(path)
                .header("Authorization", token(userId))
                .contentType(MediaType.APPLICATION_JSON)
                .content(json)).andReturn());
    }

    private String token(long userId) {
        String username;
        if (userId == ADMIN) {
            username = "admin";
        } else if (userId == ZHANG_LEI) {
            username = "zhang.lei";
        } else {
            username = "li.na";
        }
        return "Bearer " + tokenService.issue(Long.valueOf(userId), username);
    }

    private Map<String, Object> body(MvcResult result) throws Exception {
        return JsonUtils.parseMap(result.getResponse().getContentAsString());
    }

    private int code(Map<String, Object> resp) {
        return ((Number) resp.get("code")).intValue();
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> dataMap(Map<String, Object> resp) {
        return (Map<String, Object>) resp.get("data");
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> dataList(Map<String, Object> resp) {
        return (List<Map<String, Object>>) resp.get("data");
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> listOf(Object value) {
        return value == null ? Collections.<Map<String, Object>>emptyList() : (List<Map<String, Object>>) value;
    }

    private int intVal(Map<String, Object> map, String key) {
        return ((Number) map.get(key)).intValue();
    }

    private Map<String, Object> instanceOf(Map<String, Object> detailResp) {
        Map<String, Object> data = dataMap(detailResp);
        @SuppressWarnings("unchecked")
        Map<String, Object> instance = (Map<String, Object>) data.get("instance");
        return instance;
    }

    private Map<String, Object> fieldsOf(Map<String, Object> change) {
        return fieldsByField(listOf(change.get("fields")));
    }

    private Map<String, Object> fieldsByField(List<Map<String, Object>> fields) {
        Map<String, Object> byField = new LinkedHashMap<String, Object>();
        for (Map<String, Object> field : fields) {
            byField.put(String.valueOf(field.get("field")), field);
        }
        return byField;
    }

    private String fieldFrom(Map<String, Object> fields, String field) {
        @SuppressWarnings("unchecked")
        Map<String, Object> diff = (Map<String, Object>) fields.get(field);
        return diff == null ? null : (String) diff.get("from");
    }

    private String fieldTo(Map<String, Object> fields, String field) {
        @SuppressWarnings("unchecked")
        Map<String, Object> diff = (Map<String, Object>) fields.get(field);
        return diff == null ? null : (String) diff.get("to");
    }
}
