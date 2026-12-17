package com.ac.flow.engine;

import lombok.Data;

import java.io.Serializable;

/** 一次推进的结果：实例状态 + 当前节点（审批动作的返回体）。 */
@Data
public class AdvanceResult implements Serializable {

    private static final long serialVersionUID = 1L;

    private Integer instanceStatus;

    private String currentNodeCode;

    private String currentNodeName;

    public AdvanceResult() {
    }

    public AdvanceResult(Integer instanceStatus, String currentNodeCode, String currentNodeName) {
        this.instanceStatus = instanceStatus;
        this.currentNodeCode = currentNodeCode;
        this.currentNodeName = currentNodeName;
    }
}
