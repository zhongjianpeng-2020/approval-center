package com.ac.form.dto;

import lombok.Data;

import java.io.Serializable;

/** 表单列表查询条件（PLAN 3.3 第 15 号）。 */
@Data
public class FormQuery implements Serializable {

    private static final long serialVersionUID = 1L;

    private Long pageNum;

    private Long pageSize;

    /** 表单编码 / 名称模糊。 */
    private String keyword;

    private Integer status;
}
