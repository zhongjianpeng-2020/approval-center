package com.ac.log.dto;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 登录日志列表项（GET /api/v1/logs/login 的 data.list[]）：
 * id, username, userId, ip, userAgent, result, message, loginTime。
 * id / userId 用 ToStringSerializer 输出字符串，与全局 id 约定一致；loginTime 按 yyyy-MM-dd HH:mm:ss 输出。
 */
@Data
public class LoginLogVO implements Serializable {

    private static final long serialVersionUID = 1L;

    @JsonSerialize(using = ToStringSerializer.class)
    private Long id;

    private String username;

    @JsonSerialize(using = ToStringSerializer.class)
    private Long userId;

    private String ip;

    private String userAgent;

    private Integer result;

    private String message;

    private LocalDateTime loginTime;
}
