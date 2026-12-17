package com.ac.message.dto;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 消息列表项（GET /api/v1/messages 的 data.list[]）：
 * id / title / content / msgType / instanceId / instanceNo / readFlag / createTime。
 * id 与 instanceId 按契约用字符串返回（雪花 ID 超过 JS 安全整数）。
 */
@Data
public class MessageVO implements Serializable {

    private static final long serialVersionUID = 1L;

    @JsonSerialize(using = ToStringSerializer.class)
    private Long id;

    private String title;

    private String content;

    private String msgType;

    @JsonSerialize(using = ToStringSerializer.class)
    private Long instanceId;

    private String instanceNo;

    private Integer readFlag;

    private LocalDateTime createTime;
}
