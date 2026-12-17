package com.ac.flow.instance.dto;

import lombok.Data;

import java.io.Serializable;

/** 我发起的查询条件（PLAN 3.3 第 28 号）：status 支持逗号分隔。 */
@Data
public class InstanceQuery implements Serializable {

    private static final long serialVersionUID = 1L;

    private Long pageNum;

    private Long pageSize;

    /** 如 "1,2,3"。 */
    private String status;

    private String flowCode;

    private String keyword;
}
