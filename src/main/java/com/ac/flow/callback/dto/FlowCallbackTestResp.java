package com.ac.flow.callback.dto;

import lombok.Data;

import java.io.Serializable;

/** 开发/验收辅助：单次回调请求结果。 */
@Data
public class FlowCallbackTestResp implements Serializable {

    private static final long serialVersionUID = 1L;

    private Boolean success;

    private Integer responseCode;

    private String responseBody;

    private String error;
}
