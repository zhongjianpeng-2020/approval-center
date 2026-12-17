package com.ac.flow.callback.dto;

import lombok.Data;

import java.io.Serializable;
import java.util.Map;

/** 开发/验收辅助：直接发一次回调请求（不落库、不影响任何流程）。 */
@Data
public class FlowCallbackTestReq implements Serializable {

    private static final long serialVersionUID = 1L;

    private String url;

    /** POST（默认）或 GET。 */
    private String method;

    /** 请求头对象；值必须是字符串。 */
    private Map<String, String> headers;

    /** POST 请求体；GET 忽略。 */
    private String body;

    /** 可选超时秒数 1-30，默认 5。 */
    private Integer timeoutSeconds;
}
