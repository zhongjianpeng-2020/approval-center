package com.ac.flow.delegate.dto;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 委托对外视图（GET /api/v1/delegates 与 /api/v1/delegates/mine）：
 * [{id, delegatorId, delegatorName, delegateId, delegateName, flowScope, startTime, endTime, status, remark}]。
 * id 用字符串输出（与工程内其它 Long 主键接口口径一致）。
 */
@Data
public class DelegateVO implements Serializable {

    private static final long serialVersionUID = 1L;

    @JsonSerialize(using = ToStringSerializer.class)
    private Long id;

    private Long delegatorId;

    private String delegatorName;

    private Long delegateId;

    private String delegateName;

    private String flowScope;

    private LocalDateTime startTime;

    private LocalDateTime endTime;

    private Integer status;

    private String remark;
}
