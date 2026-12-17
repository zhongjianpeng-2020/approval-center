package com.ac.open.dto;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;

/** 回调日志列表项：status 0 待发 / 1 成功 / 2 死信；retryCount 为重试次数。 */
@Data
public class OpenCallbackLogVO implements Serializable {

    private static final long serialVersionUID = 1L;

    @JsonSerialize(using = ToStringSerializer.class)
    private Long id;

    private String appKey;

    private String eventType;

    private String instanceNo;

    private String payload;

    private Integer responseCode;

    private String responseBody;

    private Integer retryCount;

    private Integer status;

    private LocalDateTime nextRetryTime;

    private LocalDateTime createdTime;

    private LocalDateTime updatedTime;
}
