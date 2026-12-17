package com.ac.flow.task.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.Data;

import java.io.Serializable;

/** 审批动作返回（PLAN 3.3 第 36-38 号）：{ instanceStatus, currentNodeCode, currentNodeName }。 */
@Data
@JsonInclude(JsonInclude.Include.NON_NULL)
public class TaskActionResult implements Serializable {

    private static final long serialVersionUID = 1L;

    private Integer instanceStatus;

    private String currentNodeCode;

    private String currentNodeName;

    public TaskActionResult() {
    }

    public TaskActionResult(Integer instanceStatus) {
        this.instanceStatus = instanceStatus;
    }

    public TaskActionResult(Integer instanceStatus, String currentNodeCode, String currentNodeName) {
        this.instanceStatus = instanceStatus;
        this.currentNodeCode = currentNodeCode;
        this.currentNodeName = currentNodeName;
    }
}
