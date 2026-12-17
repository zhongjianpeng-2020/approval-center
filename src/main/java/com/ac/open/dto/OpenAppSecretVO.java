package com.ac.open.dto;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import lombok.Data;

import java.io.Serializable;

/** 创建 / 重置密钥响应：appSecret 明文只在这里返回一次，之后不可再获取。 */
@Data
public class OpenAppSecretVO implements Serializable {

    private static final long serialVersionUID = 1L;

    @JsonSerialize(using = ToStringSerializer.class)
    private Long id;

    private String appKey;

    private String appName;

    private String appSecret;
}
