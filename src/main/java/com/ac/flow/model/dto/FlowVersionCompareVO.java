package com.ac.flow.model.dto;

import com.ac.common.util.DefDiffUtils;
import lombok.Data;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;

/** 流程版本对比：GET /api/v1/flows/{id}/versions/compare?from=&to=。 */
@Data
public class FlowVersionCompareVO implements Serializable {

    private static final long serialVersionUID = 1L;

    private Integer fromVersion;

    private Integer toVersion;

    private List<NodeChange> nodeChanges = new ArrayList<NodeChange>();

    private List<EdgeChange> edgeChanges = new ArrayList<EdgeChange>();

    private List<DefDiffUtils.FieldDiff> otherChanges = new ArrayList<DefDiffUtils.FieldDiff>();

    /** 节点变更：按 nodeCode 对齐。 */
    @Data
    public static class NodeChange implements Serializable {

        private static final long serialVersionUID = 1L;

        /** ADDED / REMOVED / CHANGED。 */
        private String changeType;

        private String nodeCode;

        private String nodeName;

        private List<DefDiffUtils.FieldDiff> fields = new ArrayList<DefDiffUtils.FieldDiff>();
    }

    /** 连线变更：按 from->to 对齐；同起止点有重复连线时按 edgeType 配对，剩余按顺序配对。 */
    @Data
    public static class EdgeChange implements Serializable {

        private static final long serialVersionUID = 1L;

        /** ADDED / REMOVED / CHANGED。 */
        private String changeType;

        private String from;

        private String to;

        /** 结果侧连线类型（ADDED/CHANGED 取 to，REMOVED 取 from）。 */
        private String edgeType;

        private String fromEdgeType;

        private String toEdgeType;

        private List<DefDiffUtils.FieldDiff> fields = new ArrayList<DefDiffUtils.FieldDiff>();
    }
}
