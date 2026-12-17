package com.ac.flow.engine;

import com.ac.common.directory.UserDirectory;
import com.ac.common.util.JsonUtils;
import com.ac.common.web.BizException;
import com.ac.common.web.ResultCode;
import com.ac.form.entity.FormDef;
import com.ac.form.service.FormDefService;
import com.ac.form.service.FormSchemaValidator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 发布期静态校验（PLAN 5.7 九项），任一失败抛 61008 并把首个失败项写进 msg，
 * msg 形如「流程定义非法：条件节点 n_cond 必须有且仅有 1 条默认连线」。
 */
@Component
public class FlowDslValidator {

    private static final Logger log = LoggerFactory.getLogger(FlowDslValidator.class);

    private static final Set<String> NODE_TYPES = new HashSet<String>(
            Arrays.asList("start", "approval", "cc", "condition", "callback", "end"));

    private static final Set<String> EDGE_TYPES = new HashSet<String>(
            Arrays.asList("normal", "condition", "default"));

    /**
     * 审批人规则白名单（与 ApproverResolver 的运行时实现逐项一致）：
     * USER / ROLE / DEPT_LEADER / INITIATOR 为原有 4 种；
     * LEADER_LEVEL / DEPT_MEMBER / FORM_FIELD / SELF_SELECT 为本次新增 4 种。
     */
    private static final Set<String> RULE_TYPES = new HashSet<String>(
            Arrays.asList("USER", "ROLE", "DEPT_LEADER", "INITIATOR",
                    "LEADER_LEVEL", "DEPT_MEMBER", "FORM_FIELD", "SELF_SELECT"));

    private static final Set<String> SIGN_MODES = new HashSet<String>(Arrays.asList("ANY", "ALL"));

    private static final Set<String> OPERATORS = new HashSet<String>(Arrays.asList(
            "EQ", "NE", "GT", "GE", "LT", "LE", "IN", "CONTAINS", "NOT_CONTAINS", "IS_EMPTY", "NOT_EMPTY"));

    private static final Set<String> LOGICS = new HashSet<String>(Arrays.asList("AND", "OR"));

    private final FormDefService formDefService;
    private final UserDirectory userDirectory;

    public FlowDslValidator(FormDefService formDefService, UserDirectory userDirectory) {
        this.formDefService = formDefService;
        this.userDirectory = userDirectory;
    }

    public void validate(FlowDsl dsl, String boundFormCode) {
        // 1）结构与必填
        if (dsl == null) {
            throw illegal("JSON 无法解析");
        }
        if (isBlank(dsl.getFlowCode())) {
            throw illegal("缺少 flowCode");
        }
        if (isBlank(dsl.getStartNode())) {
            throw illegal("缺少 startNode");
        }
        if (dsl.getNodes().isEmpty()) {
            throw illegal("缺少 nodes");
        }
        // 3）节点编码唯一、nodeType 合法
        Map<String, NodeDef> nodeMap = new LinkedHashMap<String, NodeDef>();
        for (NodeDef node : dsl.getNodes()) {
            String code = node.getNodeCode();
            if (isBlank(code)) {
                throw illegal("存在 nodeCode 为空的节点");
            }
            if (nodeMap.containsKey(code)) {
                throw illegal("节点编码重复：" + code);
            }
            String type = node.getNodeType();
            if (isBlank(type) || !NODE_TYPES.contains(type.trim())) {
                throw illegal("节点 " + code + " 的 nodeType 不合法：" + type);
            }
            nodeMap.put(code, node);
        }
        // 连线两端必须存在
        for (EdgeDef edge : dsl.getEdges()) {
            if (isBlank(edge.getFrom()) || !nodeMap.containsKey(edge.getFrom())) {
                throw illegal("连线起点不存在：" + edge.getFrom());
            }
            if (isBlank(edge.getTo()) || !nodeMap.containsKey(edge.getTo())) {
                throw illegal("连线终点不存在：" + edge.getTo());
            }
            String type = FlowDsl.edgeTypeOf(edge);
            if (!EDGE_TYPES.contains(type)) {
                throw illegal("连线 " + edge.getFrom() + "->" + edge.getTo() + " 的 edgeType 不合法：" + edge.getEdgeType());
            }
        }
        // 2）start 恰好 1 个且 startNode 指向它，end 至少 1 个
        List<NodeDef> starts = dsl.nodesOfType("start");
        if (starts.size() != 1) {
            throw illegal("start 节点必须恰好 1 个，实际 " + starts.size() + " 个");
        }
        if (!starts.get(0).getNodeCode().equals(dsl.getStartNode().trim())) {
            throw illegal("startNode " + dsl.getStartNode() + " 未指向 nodeType=start 的节点");
        }
        if (dsl.nodesOfType("end").isEmpty()) {
            throw illegal("end 节点至少 1 个");
        }
        // 4）出边数量：end 无出边；condition 允许 0 条 normal 但合计 ≥1；其余恰好 1 条 normal
        for (NodeDef node : dsl.getNodes()) {
            String code = node.getNodeCode();
            String type = node.getNodeType().trim();
            List<EdgeDef> out = dsl.outEdges(code);
            int normal = 0;
            int condition = 0;
            int defaultCount = 0;
            for (EdgeDef edge : out) {
                String edgeType = FlowDsl.edgeTypeOf(edge);
                if ("normal".equals(edgeType)) {
                    normal++;
                } else if ("condition".equals(edgeType)) {
                    condition++;
                } else {
                    defaultCount++;
                }
            }
            if ("end".equals(type)) {
                if (!out.isEmpty()) {
                    throw illegal("结束节点 " + code + " 不允许有出边");
                }
                continue;
            }
            if ("condition".equals(type)) {
                if (normal + condition + defaultCount < 1) {
                    throw illegal("条件节点 " + code + " 缺少出边");
                }
                continue;
            }
            if (normal != 1) {
                throw illegal("节点 " + code + " 必须有且仅有 1 条 normal 出边，实际 " + normal + " 条");
            }
        }
        // 5）condition 节点恰好 1 条 default 出边，条件表达式运算符合法
        for (NodeDef node : dsl.nodesOfType("condition")) {
            String code = node.getNodeCode();
            int defaultCount = 0;
            for (EdgeDef edge : dsl.outEdges(code)) {
                String edgeType = FlowDsl.edgeTypeOf(edge);
                if ("default".equals(edgeType)) {
                    defaultCount++;
                }
                if ("condition".equals(edgeType)) {
                    String logic = edge.getLogic();
                    if (!isBlank(logic) && !LOGICS.contains(logic.trim().toUpperCase())) {
                        throw illegal("条件节点 " + code + " 的连线 logic 不合法：" + logic);
                    }
                    if (edge.getExpressions() != null) {
                        for (ConditionExpr expr : edge.getExpressions()) {
                            String operator = expr.getOperator();
                            if (isBlank(operator) || !OPERATORS.contains(operator.trim().toUpperCase())) {
                                throw illegal("条件节点 " + code + " 的连线表达式运算符不合法：" + operator);
                            }
                        }
                    }
                }
            }
            if (defaultCount != 1) {
                throw illegal("条件节点 " + code + " 必须有且仅有 1 条默认连线，实际 " + defaultCount + " 条");
            }
        }
        // 6）从 start 出发可达全部节点（条件分支的 default 边是遍历必走边，用全部出边）
        Map<String, Boolean> reachable = new HashMap<String, Boolean>();
        List<String> queue = new ArrayList<String>();
        queue.add(dsl.getStartNode().trim());
        while (!queue.isEmpty()) {
            String code = queue.remove(0);
            if (reachable.containsKey(code)) {
                continue;
            }
            reachable.put(code, Boolean.TRUE);
            for (EdgeDef edge : dsl.outEdges(code)) {
                if (!reachable.containsKey(edge.getTo())) {
                    queue.add(edge.getTo());
                }
            }
        }
        for (NodeDef node : dsl.getNodes()) {
            if (!reachable.containsKey(node.getNodeCode())) {
                throw illegal("存在从开始节点不可达的节点：" + node.getNodeCode());
            }
        }
        // 7）无环
        if (hasCycle(dsl)) {
            throw illegal("流程定义存在环：审批流转必须是前向无环图");
        }
        // 8）审批节点规则与签核模式
        for (NodeDef node : dsl.nodesOfType("approval")) {
            String code = node.getNodeCode();
            ApproverRule rule = node.getApproverRule();
            if (rule == null || isBlank(rule.getRuleType())) {
                throw illegal("审批节点 " + code + " 缺少 approverRule.ruleType");
            }
            String ruleType = rule.getRuleType().trim().toUpperCase();
            if (!RULE_TYPES.contains(ruleType)) {
                throw illegal("审批节点 " + code + " 的审批人规则不受支持：" + rule.getRuleType());
            }
            String signMode = node.getSignMode();
            if (isBlank(signMode)) {
                throw illegal("审批节点 " + code + " 缺少 signMode");
            }
            if (!SIGN_MODES.contains(signMode.trim().toUpperCase())) {
                throw illegal("审批节点 " + code + " 的签核模式不受支持：" + signMode);
            }
            List<String> values = rule.getValues() == null ? new ArrayList<String>() : rule.getValues();
            validateRuleValues("审批节点", "审批人", code, ruleType, values);
        }
        // 8.1）抄送节点的 approverRule（cc 节点的抄送人规则保持现状，只补静态校验）：
        //   a) 未配置 approverRule → 放行（不能报 61008）：设计器 static/js/views/designer.js 的
        //      nodeToDsl 只给 approval 节点写 approverRule，cc 节点永远不带规则；若这里强制报错，
        //      设计器产出的每一条含 cc 节点的流程都会发不出去（契约分叉，且 static 冻结不可改）。
        //      但「静默不抄送」不再无声：这里打 WARN，引擎 ApproverResolver.resolveCc 也留日志。
        //   b) 配置了 approverRule → 与审批节点同一套静态校验，配错（写错用户/角色/部门/字段）直接 61008，
        //      避免「配了却解析不到人」被运行时降级成空抄送而无人发现。
        for (NodeDef node : dsl.nodesOfType("cc")) {
            String code = node.getNodeCode();
            ApproverRule rule = node.getApproverRule();
            if (rule == null || isBlank(rule.getRuleType())) {
                log.warn("[validator] 抄送节点 {} 未配置 approverRule：发布放行，但该节点运行时不会抄送任何人"
                        + "（如需抄送请在设计器给该节点配规则，或在发起时用 ccUsers 手动追加）", code);
                continue;
            }
            String ruleType = rule.getRuleType().trim().toUpperCase();
            if (!RULE_TYPES.contains(ruleType)) {
                throw illegal("抄送节点 " + code + " 的抄送人规则不受支持：" + rule.getRuleType());
            }
            List<String> values = rule.getValues() == null ? new ArrayList<String>() : rule.getValues();
            validateRuleValues("抄送节点", "抄送人", code, ruleType, values);
        }
        // 8.2）回调节点（nodeType=callback）：流程走到该节点时异步发一次 HTTP 请求并继续流转。
        //   发布期拦截明显错误（61008），避免发起后走到节点才发现配置不可用。
        for (NodeDef node : dsl.nodesOfType("callback")) {
            String code = node.getNodeCode();
            String url = node.getCallbackUrl() == null ? "" : node.getCallbackUrl().trim();
            if (url.isEmpty()) {
                throw illegal("回调节点 " + code + " 缺少 callbackUrl");
            }
            String lowerUrl = url.toLowerCase();
            if (!lowerUrl.startsWith("http://") && !lowerUrl.startsWith("https://")) {
                throw illegal("回调节点 " + code + " 的 callbackUrl 必须以 http:// 或 https:// 开头：" + url);
            }
            String method = node.getCallbackMethod() == null ? "" : node.getCallbackMethod().trim();
            if (!method.isEmpty() && !"POST".equalsIgnoreCase(method) && !"GET".equalsIgnoreCase(method)) {
                throw illegal("回调节点 " + code + " 的 callbackMethod 只能是 POST 或 GET：" + method);
            }
            Integer timeoutSeconds = node.getCallbackTimeoutSeconds();
            if (timeoutSeconds != null && (timeoutSeconds.intValue() < 1 || timeoutSeconds.intValue() > 30)) {
                throw illegal("回调节点 " + code + " 的 callbackTimeoutSeconds 必须在 1-30 之间："
                        + timeoutSeconds);
            }
            String headersJson = node.getCallbackHeaders();
            if (headersJson != null && !headersJson.trim().isEmpty()) {
                Map<String, Object> headers;
                try {
                    headers = JsonUtils.parseMap(headersJson);
                } catch (RuntimeException e) {
                    throw illegal("回调节点 " + code + " 的 callbackHeaders 必须是合法的 JSON 对象字符串");
                }
                if (headers == null) {
                    throw illegal("回调节点 " + code + " 的 callbackHeaders 必须是合法的 JSON 对象字符串");
                }
                for (Map.Entry<String, Object> header : headers.entrySet()) {
                    if (!(header.getValue() instanceof String)) {
                        throw illegal("回调节点 " + code + " 的 callbackHeaders 值必须为字符串：" + header.getKey());
                    }
                    if (header.getKey() == null || header.getKey().trim().isEmpty()) {
                        throw illegal("回调节点 " + code + " 的 callbackHeaders 不允许空请求头名称");
                    }
                }
            }
            if (node.getCallbackBody() != null && node.getCallbackBody().length() > 10000) {
                throw illegal("回调节点 " + code + " 的 callbackBody 长度不能超过 10000 个字符");
            }
        }
        // 9）绑定的表单存在且已发布
        if (isBlank(boundFormCode)) {
            throw illegal("流程未绑定表单");
        }
        FormDef form = formDefService.getByCode(boundFormCode.trim());
        if (form == null) {
            throw illegal("绑定的表单不存在：" + boundFormCode);
        }
        if (form.getStatus() == null || form.getStatus().intValue() != 1) {
            throw illegal("绑定的表单未发布：" + boundFormCode);
        }
        // 9.1）FORM_FIELD 规则引用的 fieldKey 必须真实存在于绑定表单 Schema 中（发布期就拦掉拼写错误，
        //      否则要等发起走到该节点才报 61006）。表单 Schema 本身非法时已在表单发布期拦截，这里不重复报。
        Set<String> fieldKeys;
        try {
            fieldKeys = new HashSet<String>();
            for (Map<String, Object> field : FormSchemaValidator.requireFields(form.getSchemaJson())) {
                Object key = field.get("fieldKey");
                if (key != null) {
                    fieldKeys.add(String.valueOf(key).trim());
                }
            }
        } catch (BizException e) {
            throw e;
        } catch (RuntimeException e) {
            fieldKeys = null;
        }
        if (fieldKeys != null) {
            for (NodeDef node : dsl.nodesOfType("approval")) {
                checkFormFieldExists("审批节点", node, fieldKeys);
            }
            // 抄送节点的 FORM_FIELD 规则引用同一个表单快照，字段拼错同样在发布期拦掉
            for (NodeDef node : dsl.nodesOfType("cc")) {
                checkFormFieldExists("抄送节点", node, fieldKeys);
            }
        }
    }

    /**
     * 规则值静态校验（审批节点与抄送节点共用，文案随 nodeLabel/subject 变化）：
     * nodeLabel=「审批节点」/「抄送节点」，subject=「审批人」/「抄送人」。
     * DEPT_LEADER / INITIATOR 不需要规则值，直接放行。
     */
    private void validateRuleValues(String nodeLabel, String subject, String code, String ruleType,
                                    List<String> values) {
        if ("USER".equals(ruleType)) {
            if (values.isEmpty()) {
                throw illegal(nodeLabel + " " + code + " 的 USER 规则缺少" + subject);
            }
            for (String value : values) {
                Long userId = parseLong(value);
                if (userId == null || !userDirectory.existsUser(userId)) {
                    throw illegal(nodeLabel + " " + code + " 的" + subject + "用户不存在：" + value);
                }
            }
        } else if ("ROLE".equals(ruleType)) {
            if (values.isEmpty()) {
                throw illegal(nodeLabel + " " + code + " 的 ROLE 规则缺少角色编码");
            }
            for (String value : values) {
                if (!userDirectory.existsRole(value)) {
                    throw illegal(nodeLabel + " " + code + " 的" + subject + "角色不存在：" + value);
                }
            }
        } else if ("LEADER_LEVEL".equals(ruleType)) {
            // values 必须恰好 1 个 1..5 的层级：1=直属上级，2=上级的上级
            if (values.size() != 1) {
                throw illegal(nodeLabel + " " + code + " 的 LEADER_LEVEL 规则必须且只能有 1 个层级值（1-5）");
            }
            Long level = parseLong(values.get(0));
            if (level == null || level.longValue() < 1L || level.longValue() > 5L) {
                throw illegal(nodeLabel + " " + code + " 的 LEADER_LEVEL 层级值不合法（应为 1-5）：" + values.get(0));
            }
        } else if ("DEPT_MEMBER".equals(ruleType)) {
            // values 为非空部门 id 列表，且部门必须存在
            if (values.isEmpty()) {
                throw illegal(nodeLabel + " " + code + " 的 DEPT_MEMBER 规则缺少部门 id");
            }
            for (String value : values) {
                Long deptId = parseLong(value);
                if (deptId == null || !userDirectory.existsDept(deptId)) {
                    throw illegal(nodeLabel + " " + code + " 的" + subject + "部门不存在：" + value);
                }
            }
        } else if ("FORM_FIELD".equals(ruleType)) {
            // values 为表单字段 key（V1 人员控件值为姓名文本）；字段是否存在在第 9 步绑定表单加载后校验
            if (values.isEmpty()) {
                throw illegal(nodeLabel + " " + code + " 的 FORM_FIELD 规则缺少表单字段 key");
            }
            for (String value : values) {
                if (isBlank(value)) {
                    throw illegal(nodeLabel + " " + code + " 的 FORM_FIELD 字段 key 不能为空");
                }
            }
        } else if ("SELF_SELECT".equals(ruleType)) {
            // values 为候选审批人（可为空=全部启用用户），非空时每个候选必须是存在的用户
            for (String value : values) {
                Long userId = parseLong(value);
                if (userId == null || !userDirectory.existsUser(userId)) {
                    throw illegal(nodeLabel + " " + code + " 的 SELF_SELECT 候选" + subject + "不存在：" + value);
                }
            }
        }
    }

    /** FORM_FIELD 规则引用的 fieldKey 必须真实存在于绑定表单 Schema 中。 */
    private void checkFormFieldExists(String nodeLabel, NodeDef node, Set<String> fieldKeys) {
        ApproverRule rule = node.getApproverRule();
        if (rule == null || rule.getRuleType() == null
                || !"FORM_FIELD".equalsIgnoreCase(rule.getRuleType().trim()) || rule.getValues() == null) {
            return;
        }
        for (String value : rule.getValues()) {
            String fieldKey = value == null ? "" : value.trim();
            if (!fieldKeys.contains(fieldKey)) {
                throw illegal(nodeLabel + " " + node.getNodeCode()
                        + " 的 FORM_FIELD 字段在绑定表单中不存在：" + value);
            }
        }
    }

    private boolean hasCycle(FlowDsl dsl) {
        Map<String, Integer> state = new HashMap<String, Integer>();
        return dfs(dsl, dsl.getStartNode().trim(), state);
    }

    private boolean dfs(FlowDsl dsl, String code, Map<String, Integer> state) {
        Integer current = state.get(code);
        if (current != null) {
            return current.intValue() == 1;
        }
        state.put(code, Integer.valueOf(1));
        for (EdgeDef edge : dsl.outEdges(code)) {
            if (dfs(dsl, edge.getTo(), state)) {
                return true;
            }
        }
        state.put(code, Integer.valueOf(2));
        return false;
    }

    private Long parseLong(String value) {
        if (value == null) {
            return null;
        }
        try {
            return Long.valueOf(value.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }

    private BizException illegal(String detail) {
        return new BizException(ResultCode.FLOW_DEF_ILLEGAL.getCode(), "流程定义非法：" + detail);
    }
}
