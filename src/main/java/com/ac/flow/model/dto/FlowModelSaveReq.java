package com.ac.flow.model.dto;

import lombok.Data;

import java.io.Serializable;

/** 流程模型新增/修改请求（PLAN 3.3 第 22-23 号）。 */
@Data
public class FlowModelSaveReq implements Serializable {

    private static final long serialVersionUID = 1L;

    private String flowCode;

    private String flowName;

    private String category;

    private String formCode;

    /** PLAN 5.2 节点 DSL 的 JSON 字符串。 */
    private String nodeJson;

    private Integer allowWithdraw;

    private String remark;
}
