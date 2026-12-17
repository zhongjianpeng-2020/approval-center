package com.ac.form.dto;

import lombok.Data;

import java.io.Serializable;

/** 表单新增/修改请求（PLAN 3.3 第 17-18 号）。 */
@Data
public class FormSaveReq implements Serializable {

    private static final long serialVersionUID = 1L;

    private String formCode;

    private String formName;

    /** PLAN 3.5 表单 Schema 的 JSON 字符串。 */
    private String schemaJson;

    private String remark;
}
