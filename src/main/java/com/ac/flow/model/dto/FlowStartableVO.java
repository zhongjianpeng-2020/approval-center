package com.ac.flow.model.dto;

import lombok.Data;

import java.io.Serializable;

/** 可发起流程列表项（PLAN 3.3 第 26 号）。 */
@Data
public class FlowStartableVO implements Serializable {

    private static final long serialVersionUID = 1L;

    private String flowCode;

    private String flowName;

    private String category;

    private String formCode;

    private String formName;

    private String remark;

    private Integer fieldCount;
}
