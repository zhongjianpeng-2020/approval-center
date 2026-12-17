package com.ac.report.dto;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import lombok.Data;

import java.io.Serializable;

/**
 * 部门对比（需求 4.9.3 第 4 条，GET /api/v1/reports/by-dept）。
 * deptId 用 ToStringSerializer 输出字符串，避免前端 Long 精度丢失（与全局 id 约定一致）；
 * 部门名由聚合 SQL 的 LEFT JOIN sys_dept 一次取回，不做逐部门查询。
 */
@Data
public class ReportByDeptVO implements Serializable {

    private static final long serialVersionUID = 1L;

    @JsonSerialize(using = ToStringSerializer.class)
    private Long deptId;

    private String deptName;

    private Long startCount;

    private Long avgDurationSeconds;

    /** 超时率，0 ~ 1，保留 4 位小数。 */
    private Double timeoutRate;

    @JsonIgnore
    private Double avgSeconds;

    @JsonIgnore
    private Long taskCount;

    @JsonIgnore
    private Long timeoutCount;
}
