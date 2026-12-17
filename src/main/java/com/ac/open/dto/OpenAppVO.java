package com.ac.open.dto;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;

/** 开放应用列表项：刻意不含 appSecret，密钥只在创建/重置响应里出现一次。 */
@Data
public class OpenAppVO implements Serializable {

    private static final long serialVersionUID = 1L;

    @JsonSerialize(using = ToStringSerializer.class)
    private Long id;

    private String appKey;

    private String appName;

    private String callbackUrl;

    private Integer status;

    private String remark;

    private LocalDateTime createdTime;

    private LocalDateTime updatedTime;
}
