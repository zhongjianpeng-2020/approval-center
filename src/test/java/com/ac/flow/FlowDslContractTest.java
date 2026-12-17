package com.ac.flow;

import com.ac.common.directory.UserDirectory;
import com.ac.common.web.BizException;
import com.ac.flow.engine.FlowDsl;
import com.ac.flow.engine.FlowDslValidator;
import com.ac.form.entity.FormDef;
import com.ac.form.service.FormDefService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 契约测试：流程设计器（static/js/views/designer.js）能选出来的每一种取值，
 * 后端 FlowDslValidator 发布期校验都必须接受；非法值必须拒绝（61008）。
 * 与 FormWidgetContractTest 同一思路：前端能选、保存却 61008 属于契约分叉，必须被测试拦住。
 *
 * <p>前端 designer.js 的取值来源（逐字对照）：</p>
 * <ul>
 *   <li>PALETTE / NODE_TYPES：start / approval / condition / cc / end</li>
 *   <li>EDGE_TYPE_OPTIONS：normal / condition / default</li>
 *   <li>RULE_OPTIONS：DEPT_LEADER / INITIATOR / USER / ROLE</li>
 *   <li>SIGN_MODE_OPTIONS：ANY / ALL</li>
 * </ul>
 *
 * <p>后端 ApproverResolver 已实现 8 种 ruleType：原有 USER / ROLE / DEPT_LEADER / INITIATOR，
 * 以及新增 LEADER_LEVEL / DEPT_MEMBER / SELF_SELECT / FORM_FIELD。新增 4 种在发布期必须被接受
 * （见 {@link #newApproverRuleTypesWithValidValuesAreAccepted()}），非法取值仍必须拒绝
 * （见 {@link #newApproverRuleTypesWithInvalidValuesAreRejected()}）。</p>
 */
public class FlowDslContractTest {

    /** 与 designer.js 的 NODE_TYPES 逐字一致。 */
    private static final List<String> DESIGNER_NODE_TYPES =
            Arrays.asList("start", "approval", "condition", "cc", "end");

    /** 与 designer.js 的 EDGE_TYPE_OPTIONS 逐字一致。 */
    private static final List<String> DESIGNER_EDGE_TYPES = Arrays.asList("normal", "condition", "default");

    /** 与 designer.js 的 RULE_OPTIONS 逐字一致。 */
    private static final List<String> DESIGNER_RULE_TYPES =
            Arrays.asList("USER", "ROLE", "DEPT_LEADER", "INITIATOR");

    /** 与 designer.js 的 SIGN_MODE_OPTIONS 逐字一致。 */
    private static final List<String> DESIGNER_SIGN_MODES = Arrays.asList("ANY", "ALL");

    /** 本次新增、由 ApproverResolver 实现的 4 种审批人规则（发布期白名单必须同步放开）。 */
    private static final List<String> NEW_RULE_TYPES =
            Arrays.asList("LEADER_LEVEL", "DEPT_MEMBER", "SELF_SELECT", "FORM_FIELD");

    private FlowDslValidator validator;

    @BeforeEach
    public void setUp() {
        FormDefService formDefService = mock(FormDefService.class);
        UserDirectory userDirectory = mock(UserDirectory.class);
        FormDef form = new FormDef();
        form.setFormCode("leave_form");
        form.setFormName("请假单");
        form.setStatus(Integer.valueOf(1));
        form.setVersionNo(Integer.valueOf(1));
        // 与 data.sql 的 leave_form 同构：FORM_FIELD 规则的 fieldKey 校验要按真实 Schema 走
        form.setSchemaJson("{\"version\":1,\"cols\":2,\"fields\":["
                + "{\"fieldKey\":\"reason\",\"label\":\"请假事由\",\"widget\":\"textarea\",\"required\":true},"
                + "{\"fieldKey\":\"days\",\"label\":\"请假天数\",\"widget\":\"number\",\"required\":true}]}");
        when(formDefService.getByCode("leave_form")).thenReturn(form);
        // 演示数据：1001=admin；EMPLOYEE 是内置角色编码（data.sql）；部门 2 技术部 / 3 人事部存在
        when(userDirectory.existsUser(any())).thenReturn(Boolean.TRUE);
        when(userDirectory.existsRole(any())).thenReturn(Boolean.TRUE);
        when(userDirectory.existsDept(any())).thenReturn(Boolean.TRUE);
        // 负向取值：部门 999 不存在、用户 9999 不存在
        when(userDirectory.existsDept(Long.valueOf(999L))).thenReturn(Boolean.FALSE);
        when(userDirectory.existsUser(Long.valueOf(9999L))).thenReturn(Boolean.FALSE);
        validator = new FlowDslValidator(formDefService, userDirectory);
    }

    /* ---------------- 合法取值：设计器能选的，后端必须全部接受 ---------------- */

    @Test
    public void designerNodeTypesMustAllBeAccepted() {
        for (String nodeType : DESIGNER_NODE_TYPES) {
            String json = dslUsingNodeType(nodeType);
            try {
                validator.validate(FlowDsl.parse(json), "leave_form");
            } catch (RuntimeException e) {
                fail("后端不接受设计器提供的 nodeType：" + nodeType + "，实际报错：" + e.getMessage());
            }
        }
    }

    @Test
    public void designerEdgeTypesMustAllBeAccepted() {
        for (String edgeType : DESIGNER_EDGE_TYPES) {
            String json = dslUsingEdgeType(edgeType);
            // 防止「模板里其实没用到该 edgeType」的假覆盖
            if (!json.contains("\"edgeType\":\"" + edgeType + "\"")) {
                fail("测试模板没有真正用到 edgeType：" + edgeType);
            }
            try {
                validator.validate(FlowDsl.parse(json), "leave_form");
            } catch (RuntimeException e) {
                fail("后端不接受设计器提供的 edgeType：" + edgeType + "，实际报错：" + e.getMessage());
            }
        }
    }

    @Test
    public void designerRuleTypesMustAllBeAccepted() {
        for (String ruleType : DESIGNER_RULE_TYPES) {
            String json = straightApprovalDsl(approvalNode("n_approval", ruleType, valuesOf(ruleType), "ANY"));
            try {
                validator.validate(FlowDsl.parse(json), "leave_form");
            } catch (RuntimeException e) {
                fail("后端不接受设计器提供的 approverRule.ruleType：" + ruleType + "，实际报错：" + e.getMessage());
            }
        }
    }

    @Test
    public void designerSignModesMustAllBeAccepted() {
        for (String signMode : DESIGNER_SIGN_MODES) {
            String json = straightApprovalDsl(approvalNode("n_approval", "USER", "[\"1001\"]", signMode));
            try {
                validator.validate(FlowDsl.parse(json), "leave_form");
            } catch (RuntimeException e) {
                fail("后端不接受设计器提供的 signMode：" + signMode + "，实际报错：" + e.getMessage());
            }
        }
    }

    /* ---------------- 非法取值：必须拒绝（61008） ---------------- */

    @Test
    public void illegalNodeTypeIsRejected() {
        String json = dsl("{\"nodeCode\":\"n_start\",\"nodeType\":\"start\",\"nodeName\":\"开始\"},"
                + "{\"nodeCode\":\"n_foo\",\"nodeType\":\"foo\",\"nodeName\":\"非法\"},"
                + "{\"nodeCode\":\"n_end\",\"nodeType\":\"end\",\"nodeName\":\"结束\"}",
                normalEdge("n_start", "n_foo") + "," + normalEdge("n_foo", "n_end"));
        assertIllegal(json, "nodeType=foo");
    }

    @Test
    public void illegalEdgeTypeIsRejected() {
        String json = dsl("{\"nodeCode\":\"n_start\",\"nodeType\":\"start\",\"nodeName\":\"开始\"},"
                + approvalNode("n_approval", "USER", "[\"1001\"]", "ANY") + ","
                + "{\"nodeCode\":\"n_end\",\"nodeType\":\"end\",\"nodeName\":\"结束\"}",
                "{\"edgeType\":\"foo\",\"from\":\"n_start\",\"to\":\"n_approval\",\"priority\":1},"
                + normalEdge("n_approval", "n_end"));
        assertIllegal(json, "edgeType=foo");
    }

    @Test
    public void illegalRuleTypeIsRejected() {
        String json = straightApprovalDsl(approvalNode("n_approval", "FOO", "[\"1001\"]", "ANY"));
        assertIllegal(json, "approverRule.ruleType=FOO");
    }

    @Test
    public void illegalSignModeIsRejected() {
        String json = straightApprovalDsl(approvalNode("n_approval", "USER", "[\"1001\"]", "SEQ"));
        assertIllegal(json, "signMode=SEQ");
    }

    @Test
    public void missingSignModeIsRejected() {
        String json = straightApprovalDsl("{\"nodeCode\":\"n_approval\",\"nodeType\":\"approval\","
                + "\"nodeName\":\"审批\",\"approverRule\":{\"ruleType\":\"USER\",\"values\":[\"1001\"]}}");
        assertIllegal(json, "缺少 signMode");
    }

    /**
     * 本次实现的 4 种 ruleType：设计器与后端已同步放开，发布期必须接受合法取值。
     * （原 ruleTypesNotOfferedByDesignerAreRejectedToday 用例随实现翻转，不是删除。）
     */
    @Test
    public void newApproverRuleTypesWithValidValuesAreAccepted() {
        for (String ruleType : NEW_RULE_TYPES) {
            String json = straightApprovalDsl(approvalNode("n_approval", ruleType, valuesOf(ruleType), "ANY"));
            try {
                validator.validate(FlowDsl.parse(json), "leave_form");
            } catch (RuntimeException e) {
                fail("后端不接受新增规则 " + ruleType + " 的合法取值，实际报错：" + e.getMessage());
            }
        }
    }

    /**
     * 新增规则的取值校验不能因为放开白名单而放宽：非法层级 / 不存在部门 / 表单里没有的字段 /
     * 不存在的候选审批人，发布期仍必须 61008。
     */
    @Test
    public void newApproverRuleTypesWithInvalidValuesAreRejected() {
        assertIllegal(straightApprovalDsl(approvalNode("n_approval", "LEADER_LEVEL", "[]", "ANY")),
                "LEADER_LEVEL 缺少层级值");
        assertIllegal(straightApprovalDsl(approvalNode("n_approval", "LEADER_LEVEL", "[\"0\"]", "ANY")),
                "LEADER_LEVEL=0");
        assertIllegal(straightApprovalDsl(approvalNode("n_approval", "LEADER_LEVEL", "[\"6\"]", "ANY")),
                "LEADER_LEVEL=6");
        assertIllegal(straightApprovalDsl(approvalNode("n_approval", "LEADER_LEVEL", "[\"abc\"]", "ANY")),
                "LEADER_LEVEL=abc");
        assertIllegal(straightApprovalDsl(approvalNode("n_approval", "DEPT_MEMBER", "[]", "ANY")),
                "DEPT_MEMBER 缺少部门 id");
        assertIllegal(straightApprovalDsl(approvalNode("n_approval", "DEPT_MEMBER", "[\"999\"]", "ANY")),
                "DEPT_MEMBER 部门不存在");
        assertIllegal(straightApprovalDsl(approvalNode("n_approval", "FORM_FIELD", "[]", "ANY")),
                "FORM_FIELD 缺少字段 key");
        assertIllegal(straightApprovalDsl(approvalNode("n_approval", "FORM_FIELD", "[\"noSuchField\"]", "ANY")),
                "FORM_FIELD 字段不在绑定表单中");
        assertIllegal(straightApprovalDsl(approvalNode("n_approval", "SELF_SELECT", "[\"9999\"]", "ANY")),
                "SELF_SELECT 候选审批人不存在");
    }

    /* ---------------- cc 节点的抄送人规则（发布期校验口径） ---------------- */

    /**
     * cc 节点未配置 approverRule：发布期必须放行。
     * 理由：设计器 static/js/views/designer.js 的 nodeToDsl 只给 approval 节点写 approverRule，
     * cc 节点永远不带规则；若在这里报 61008，设计器产出的每一张含 cc 节点的流程都发不出去（契约分叉）。
     * 「没有抄送人」不再静默：FlowDslValidator 打 WARN，运行时 ApproverResolver.resolveCc 也留日志，
     * 流程照常流转（抄送不阻塞）。
     */
    @Test
    public void ccNodeWithoutApproverRuleIsAccepted() {
        try {
            validator.validate(FlowDsl.parse(dslUsingNodeType("cc")), "leave_form");
        } catch (RuntimeException e) {
            fail("cc 节点未配置 approverRule 时必须放行（设计器就是这样产出的），实际报错：" + e.getMessage());
        }
    }

    /**
     * 但 cc 节点一旦声明了 approverRule，就必须是合法规则：配错直接 61008，
     * 不允许运行时降级成「无人抄送」把配置错误吞掉。
     */
    @Test
    public void ccNodeWithIllegalApproverRuleIsRejected() {
        assertIllegal(ccDsl(ccNode("SIDE", "[]")), "cc 节点规则类型不受支持");
        assertIllegal(ccDsl(ccNode("USER", "[\"9999\"]")), "cc 节点抄送用户不存在");
        assertIllegal(ccDsl(ccNode("LEADER_LEVEL", "[\"0\"]")), "cc 节点 LEADER_LEVEL 越界");
        assertIllegal(ccDsl(ccNode("FORM_FIELD", "[\"noSuchField\"]")), "cc 节点 FORM_FIELD 字段不在绑定表单");
    }

    /** cc 节点配置了合法规则：发布期必须接受（与审批节点同一套规则白名单与取值校验）。 */
    @Test
    public void ccNodeWithLegalApproverRuleIsAccepted() {
        for (String ruleType : NEW_RULE_TYPES) {
            try {
                validator.validate(FlowDsl.parse(ccDsl(ccNode(ruleType, valuesOf(ruleType)))), "leave_form");
            } catch (RuntimeException e) {
                fail("cc 节点不接受合法规则 " + ruleType + "，实际报错：" + e.getMessage());
            }
        }
        try {
            validator.validate(FlowDsl.parse(ccDsl(ccNode("INITIATOR", "[]"))), "leave_form");
        } catch (RuntimeException e) {
            fail("cc 节点的 INITIATOR 规则应被接受，实际报错：" + e.getMessage());
        }
    }

    /* ---------------- 模板 ---------------- */

    /** start → approval → end，全部 normal 出边。 */
    private String straightApprovalDsl(String approvalNodeJson) {
        return dsl("{\"nodeCode\":\"n_start\",\"nodeType\":\"start\",\"nodeName\":\"开始\"},"
                + approvalNodeJson + ","
                + "{\"nodeCode\":\"n_end\",\"nodeType\":\"end\",\"nodeName\":\"结束\"}",
                normalEdge("n_start", "n_approval") + "," + normalEdge("n_approval", "n_end"));
    }

    /** 每种 nodeType 的合法最小图：测试节点自己一定出现在图上。 */
    private String dslUsingNodeType(String nodeType) {
        if ("cc".equals(nodeType)) {
            return dsl("{\"nodeCode\":\"n_start\",\"nodeType\":\"start\",\"nodeName\":\"开始\"},"
                    + "{\"nodeCode\":\"n_cc\",\"nodeType\":\"cc\",\"nodeName\":\"抄送\"},"
                    + "{\"nodeCode\":\"n_end\",\"nodeType\":\"end\",\"nodeName\":\"结束\"}",
                    normalEdge("n_start", "n_cc") + "," + normalEdge("n_cc", "n_end"));
        }
        if ("condition".equals(nodeType)) {
            return dsl("{\"nodeCode\":\"n_start\",\"nodeType\":\"start\",\"nodeName\":\"开始\"},"
                    + "{\"nodeCode\":\"n_cond\",\"nodeType\":\"condition\",\"nodeName\":\"条件\"},"
                    + approvalNode("n_approval", "USER", "[\"1001\"]", "ANY") + ","
                    + "{\"nodeCode\":\"n_end\",\"nodeType\":\"end\",\"nodeName\":\"结束\"}",
                    normalEdge("n_start", "n_cond") + ","
                    + "{\"edgeType\":\"condition\",\"from\":\"n_cond\",\"to\":\"n_approval\",\"priority\":1},"
                    + "{\"edgeType\":\"default\",\"from\":\"n_cond\",\"to\":\"n_end\",\"priority\":99},"
                    + normalEdge("n_approval", "n_end"));
        }
        // start / approval / end 都由这条主干覆盖
        return straightApprovalDsl(approvalNode("n_approval", "USER", "[\"1001\"]", "ANY"));
    }

    /** 每种 edgeType 的合法最小图（normal 走主干；condition/default 必须挂在条件节点上）。 */
    private String dslUsingEdgeType(String edgeType) {
        if ("normal".equals(edgeType)) {
            return straightApprovalDsl(approvalNode("n_approval", "USER", "[\"1001\"]", "ANY"));
        }
        return dslUsingNodeType("condition");
    }

    private static String valuesOf(String ruleType) {
        if ("USER".equals(ruleType)) {
            return "[\"1001\"]";
        }
        if ("ROLE".equals(ruleType)) {
            return "[\"EMPLOYEE\"]";
        }
        // 新增 4 种规则的合法取值：层级 2、部门 2、表单字段 reason、候选审批人 1001
        if ("LEADER_LEVEL".equals(ruleType)) {
            return "[\"2\"]";
        }
        if ("DEPT_MEMBER".equals(ruleType)) {
            return "[\"2\"]";
        }
        if ("FORM_FIELD".equals(ruleType)) {
            return "[\"reason\"]";
        }
        if ("SELF_SELECT".equals(ruleType)) {
            return "[\"1001\"]";
        }
        return "[]";
    }

    private static String approvalNode(String code, String ruleType, String valuesJson, String signMode) {
        return "{\"nodeCode\":\"" + code + "\",\"nodeType\":\"approval\",\"nodeName\":\"" + code + "\","
                + "\"approverRule\":{\"ruleType\":\"" + ruleType + "\",\"values\":" + valuesJson + "},"
                + "\"signMode\":\"" + signMode + "\"}";
    }

    private static String normalEdge(String from, String to) {
        return "{\"edgeType\":\"normal\",\"from\":\"" + from + "\",\"to\":\"" + to + "\",\"priority\":1}";
    }

    /** start → cc → end，cc 节点带给定 approverRule（用于 cc 节点的发布期规则校验）。 */
    private String ccDsl(String ccJson) {
        return dsl("{\"nodeCode\":\"n_start\",\"nodeType\":\"start\",\"nodeName\":\"开始\"},"
                + ccJson + ","
                + "{\"nodeCode\":\"n_end\",\"nodeType\":\"end\",\"nodeName\":\"结束\"}",
                normalEdge("n_start", "n_cc") + "," + normalEdge("n_cc", "n_end"));
    }

    private static String ccNode(String ruleType, String valuesJson) {
        return "{\"nodeCode\":\"n_cc\",\"nodeType\":\"cc\",\"nodeName\":\"抄送\","
                + "\"approverRule\":{\"ruleType\":\"" + ruleType + "\",\"values\":" + valuesJson + "}}";
    }

    private static String dsl(String nodes, String edges) {
        return "{\"flowCode\":\"leave_flow\",\"startNode\":\"n_start\","
                + "\"nodes\":[" + nodes + "],\"edges\":[" + edges + "]}";
    }

    private void assertIllegal(String json, String hint) {
        try {
            validator.validate(FlowDsl.parse(json), "leave_form");
            fail(hint + " 应被发布期校验拒绝（61008），实际通过了");
        } catch (BizException e) {
            assertEquals(61008, e.getCode(), hint + " 的错误码应为 61008，实际：" + e.getCode()
                    + " msg=" + e.getMessage());
        }
    }
}
