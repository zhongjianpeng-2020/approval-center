package com.ac.flow.model.dto;

import lombok.Data;

import java.io.Serializable;

/** 流程模型列表查询条件（PLAN 3.3 第 20 号）。 */
@Data
public class FlowQuery implements Serializable {

    private static final long serialVersionUID = 1L;

    private Long pageNum;

    private Long pageSize;

    private String keyword;

    private Integer status;
}
