package com.ac.flow.cc.dto;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 我的抄送列表项（GET /api/v1/cc/my 的 data.list[]）：
 * id / instanceId / instanceNo / title / flowName / nodeName / initiatorName / readFlag / createTime。
 * id 与 instanceId 按契约用字符串返回（雪花 ID 超过 JS 安全整数）。
 */
@Data
public class CcItemVO implements Serializable {

    private static final long serialVersionUID = 1L;

    @JsonSerialize(using = ToStringSerializer.class)
    private Long id;

    @JsonSerialize(using = ToStringSerializer.class)
    private Long instanceId;

    private String instanceNo;

    private String title;

    private String flowName;

    private String nodeName;

    private String initiatorName;

    /** 0 未读 1 已读。 */
    private Integer readFlag;

    private LocalDateTime createTime;
}
