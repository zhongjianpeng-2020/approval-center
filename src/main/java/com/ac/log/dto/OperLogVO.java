package com.ac.log.dto;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 操作日志列表项（GET /api/v1/logs/oper 的 data.list[]）：
 * id, module, action, method, uri, requestParams, httpStatus, costMs, operatorId, operatorName, ip, traceId, createdTime。
 * id / operatorId 用 ToStringSerializer 输出字符串，与全局 id 约定一致；createdTime 按 yyyy-MM-dd HH:mm:ss 输出。
 */
@Data
public class OperLogVO implements Serializable {

    private static final long serialVersionUID = 1L;

    @JsonSerialize(using = ToStringSerializer.class)
    private Long id;

    private String module;

    private String action;

    private String method;

    private String uri;

    private String requestParams;

    private Integer httpStatus;

    private Integer costMs;

    @JsonSerialize(using = ToStringSerializer.class)
    private Long operatorId;

    private String operatorName;

    private String ip;

    private String traceId;

    private LocalDateTime createdTime;
}
