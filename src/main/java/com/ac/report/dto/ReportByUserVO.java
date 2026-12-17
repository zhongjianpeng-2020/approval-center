package com.ac.report.dto;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import lombok.Data;

import java.io.Serializable;

/**
 * 个人工作量（需求 4.9.3 第 5 条，GET /api/v1/reports/by-user）：按审批人统计处理量、平均处理时长、超时次数。
 * 仅管理员可见（控制器标注 @RequirePerm("system:user:list")）。
 */
@Data
public class ReportByUserVO implements Serializable {

    private static final long serialVersionUID = 1L;

    @JsonSerialize(using = ToStringSerializer.class)
    private Long userId;

    private String userName;

    private Long doneCount;

    private Long avgHandleSeconds;

    private Long timeoutCount;

    @JsonIgnore
    private Double avgHandleSecondsRaw;
}
