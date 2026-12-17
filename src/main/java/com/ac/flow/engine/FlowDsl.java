package com.ac.flow.engine;

import com.ac.common.util.JsonUtils;
import lombok.Data;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;

/**
 * 流程 DSL（node_json 反序列化结果，PLAN 5.2）。
 * 只做结构承载与邻接查询，不含业务分支。
 */
@Data
public class FlowDsl implements Serializable {

    private static final long serialVersionUID = 1L;

    private String flowCode;

    private String startNode;

    private List<NodeDef> nodes = new ArrayList<NodeDef>();

    private List<EdgeDef> edges = new ArrayList<EdgeDef>();

    /** 解析 node_json；失败抛 IllegalArgumentException，由调用方转 61008。 */
    public static FlowDsl parse(String nodeJson) {
        if (nodeJson == null || nodeJson.trim().isEmpty()) {
            throw new IllegalArgumentException("流程定义 JSON 为空");
        }
        FlowDsl dsl = JsonUtils.parseObject(nodeJson, FlowDsl.class);
        if (dsl == null) {
            throw new IllegalArgumentException("流程定义 JSON 为空");
        }
        if (dsl.getNodes() == null) {
            dsl.setNodes(new ArrayList<NodeDef>());
        }
        if (dsl.getEdges() == null) {
            dsl.setEdges(new ArrayList<EdgeDef>());
        }
        return dsl;
    }

    public NodeDef node(String nodeCode) {
        if (nodeCode == null) {
            return null;
        }
        for (NodeDef node : nodes) {
            if (nodeCode.equals(node.getNodeCode())) {
                return node;
            }
        }
        return null;
    }

    public List<EdgeDef> outEdges(String nodeCode) {
        List<EdgeDef> result = new ArrayList<EdgeDef>();
        for (EdgeDef edge : edges) {
            if (edge.getFrom() != null && edge.getFrom().equals(nodeCode)) {
                result.add(edge);
            }
        }
        return result;
    }

    public List<NodeDef> nodesOfType(String nodeType) {
        List<NodeDef> result = new ArrayList<NodeDef>();
        for (NodeDef node : nodes) {
            if (nodeType != null && nodeType.equals(node.getNodeType())) {
                result.add(node);
            }
        }
        return result;
    }

    /** 边类型：空视为 normal（DSL 里显式写 normal 更清晰，但缺省按普通连线处理）。 */
    public static String edgeTypeOf(EdgeDef edge) {
        String type = edge.getEdgeType();
        if (type == null || type.trim().isEmpty()) {
            return "normal";
        }
        return type.trim().toLowerCase();
    }
}
