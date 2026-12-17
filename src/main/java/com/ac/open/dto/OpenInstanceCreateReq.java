package com.ac.open.dto;

import lombok.Data;

import java.io.Serializable;
import java.util.Map;

/** 第三方发起审批请求：body {flowCode, title, formData, idempotencyKey}。 */
@Data
public class OpenInstanceCreateReq implements Serializable {

    private static final long serialVersionUID = 1L;

    private String flowCode;

    private String title;

    private Map<String, Object> formData;

    /** 幂等键：同一 app 同一 key 重复提交返回首次结果。 */
    private String idempotencyKey;
}
