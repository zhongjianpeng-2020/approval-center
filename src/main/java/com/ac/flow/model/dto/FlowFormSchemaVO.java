package com.ac.flow.model.dto;

import lombok.Data;

import java.io.Serializable;

/**
 * 发起页表单契约（登录即可读，最小暴露面）：
 * {flowCode, flowName, formCode, formName, formSchema}。
 * formSchema 是流程绑定的「已发布」表单的 schema_json 原文（字符串，前端自行 JSON.parse）。
 */
@Data
public class FlowFormSchemaVO implements Serializable {

    private static final long serialVersionUID = 1L;

    private String flowCode;

    private String flowName;

    private String formCode;

    private String formName;

    /** form_def.schema_json 原文。 */
    private String formSchema;
}
