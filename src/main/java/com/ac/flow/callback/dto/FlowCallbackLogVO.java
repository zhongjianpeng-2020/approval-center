package com.ac.flow.callback.dto;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;

/** 回调日志列表项；id 与 instanceId 按字符串返回，避免前端 JS 丢失精度。 */
@Data
public class FlowCallbackLogVO implements Serializable {

    private static final long serialVersionUID = 1L;

    @JsonSerialize(using = ToStringSerializer.class)
    private Long id;

    @JsonSerialize(using = ToStringSerializer.class)
    private Long instanceId;

    private String instanceNo;

    private String flowCode;

    private String nodeCode;

    private String nodeName;

    private String url;

    private String method;

    /** 0 待发/待重试 1 成功 2 失败/死信。 */
    private Integer status;

    private Integer responseCode;

    private String responseBody;

    private String error;

    private Integer retryCount;

    private LocalDateTime nextRetryTime;

    private LocalDateTime createTime;
}
