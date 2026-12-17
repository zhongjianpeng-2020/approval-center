package com.ac.flow.engine;

import com.ac.common.util.JsonUtils;
import com.ac.common.web.BizException;
import com.ac.common.web.ResultCode;
import com.ac.flow.instance.entity.FlowInstance;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * 条件选边（PLAN 5.4.1）：condition 边按 priority 升序逐条求值，命中即选；都不中取 default 边。
 */
@Component
public class ConditionEvaluator {

    public String nextNodeCode(FlowDsl dsl, NodeDef conditionNode, FlowInstance instance,
                               Map<String, Object> formData) {
        List<EdgeDef> conditionEdges = new ArrayList<EdgeDef>();
        EdgeDef defaultEdge = null;
        for (EdgeDef edge : dsl.outEdges(conditionNode.getNodeCode())) {
            String type = FlowDsl.edgeTypeOf(edge);
            if ("condition".equals(type)) {
                conditionEdges.add(edge);
            } else if ("default".equals(type) && defaultEdge == null) {
                defaultEdge = edge;
            }
        }
        conditionEdges.sort(new Comparator<EdgeDef>() {
            @Override
            public int compare(EdgeDef left, EdgeDef right) {
                int l = left.getPriority() == null ? 1 : left.getPriority().intValue();
                int r = right.getPriority() == null ? 1 : right.getPriority().intValue();
                return Integer.compare(l, r);
            }
        });
        for (EdgeDef edge : conditionEdges) {
            if (matches(edge, instance, formData)) {
                return edge.getTo();
            }
        }
        if (defaultEdge != null) {
            return defaultEdge.getTo();
        }
        throw new BizException(ResultCode.NEXT_NODE_FAILED.getCode(),
                "下一节点解析失败：条件节点 " + conditionNode.getNodeCode() + " 没有匹配连线且缺少默认连线");
    }

    private boolean matches(EdgeDef edge, FlowInstance instance, Map<String, Object> formData) {
        List<ConditionExpr> expressions = edge.getExpressions();
        if (expressions == null || expressions.isEmpty()) {
            return true;
        }
        boolean or = "OR".equalsIgnoreCase(edge.getLogic() == null ? "AND" : edge.getLogic().trim());
        for (ConditionExpr expr : expressions) {
            boolean matched = eval(expr, instance, formData);
            if (or && matched) {
                return true;
            }
            if (!or && !matched) {
                return false;
            }
        }
        return !or;
    }

    private boolean eval(ConditionExpr expr, FlowInstance instance, Map<String, Object> formData) {
        if (expr == null || expr.getField() == null) {
            return false;
        }
        String field = expr.getField().trim();
        Object actual = formData == null ? null : formData.get(field);
        if (actual == null) {
            if ("initiatorDeptId".equals(field)) {
                actual = instance.getDeptId();
            } else if ("initiatorId".equals(field)) {
                actual = instance.getInitiatorId();
            }
        }
        String operator = expr.getOperator() == null ? "" : expr.getOperator().trim().toUpperCase();
        Object expected = expr.getValue();
        if ("IS_EMPTY".equals(operator)) {
            return JsonUtils.isJson("{}") && isBlankValue(actual);
        }
        if ("NOT_EMPTY".equals(operator)) {
            return !isBlankValue(actual);
        }
        if ("EQ".equals(operator)) {
            return compare(actual, expected) == 0;
        }
        if ("NE".equals(operator)) {
            return compare(actual, expected) != 0;
        }
        if ("GT".equals(operator)) {
            return compare(actual, expected) > 0;
        }
        if ("GE".equals(operator)) {
            return compare(actual, expected) >= 0;
        }
        if ("LT".equals(operator)) {
            return compare(actual, expected) < 0;
        }
        if ("LE".equals(operator)) {
            return compare(actual, expected) <= 0;
        }
        if ("CONTAINS".equals(operator)) {
            return contains(actual, expected);
        }
        if ("NOT_CONTAINS".equals(operator)) {
            return !contains(actual, expected);
        }
        if ("IN".equals(operator)) {
            if (expected instanceof Collection) {
                for (Object item : (Collection<?>) expected) {
                    if (compare(actual, item) == 0) {
                        return true;
                    }
                }
            }
            return false;
        }
        return false;
    }

    private int compare(Object actual, Object expected) {
        if (actual == null && expected == null) {
            return 0;
        }
        if (actual == null) {
            return -1;
        }
        if (expected == null) {
            return 1;
        }
        BigDecimal left = toDecimal(actual);
        BigDecimal right = toDecimal(expected);
        if (left != null && right != null) {
            return left.compareTo(right);
        }
        return String.valueOf(actual).compareTo(String.valueOf(expected));
    }

    private boolean contains(Object actual, Object expected) {
        if (actual == null) {
            return false;
        }
        if (actual instanceof Collection) {
            for (Object item : (Collection<?>) actual) {
                if (compare(item, expected) == 0) {
                    return true;
                }
            }
            return false;
        }
        return expected != null && String.valueOf(actual).contains(String.valueOf(expected));
    }

    private BigDecimal toDecimal(Object value) {
        if (value instanceof Number) {
            return new BigDecimal(String.valueOf(value));
        }
        if (value instanceof CharSequence) {
            String text = value.toString().trim();
            if (text.isEmpty()) {
                return null;
            }
            try {
                return new BigDecimal(text);
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return null;
    }

    private boolean isBlankValue(Object value) {
        if (value == null) {
            return true;
        }
        if (value instanceof CharSequence) {
            return value.toString().trim().isEmpty();
        }
        if (value instanceof Collection) {
            return ((Collection<?>) value).isEmpty();
        }
        return false;
    }
}
