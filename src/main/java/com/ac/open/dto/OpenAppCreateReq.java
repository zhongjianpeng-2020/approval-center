package com.ac.open.dto;

import lombok.Data;

import java.io.Serializable;

/** 创建开放应用请求：body {appName, appKey, callbackUrl, remark}。 */
@Data
public class OpenAppCreateReq implements Serializable {

    private static final long serialVersionUID = 1L;

    private String appName;

    private String appKey;

    private String callbackUrl;

    private String remark;
}
