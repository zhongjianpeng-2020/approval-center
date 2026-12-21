package com.ac.open.dto;

import lombok.Data;

import java.io.Serializable;

/**
 * 修改开放应用请求：body {appName, callbackUrl, remark}。
 * appKey 与 appSecret 不可通过修改接口变更：body 中即使传入也会被忽略（本 DTO 不接收这两个字段）。
 */
@Data
public class OpenAppUpdateReq implements Serializable {

    private static final long serialVersionUID = 1L;

    private String appName;

    private String callbackUrl;

    private String remark;
}
