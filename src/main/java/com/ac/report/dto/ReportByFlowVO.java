package com.ac.report.dto;

import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.Data;

import java.io.Serializable;

/**
 * 模板排行（需求 4.9.3 第 3 条，GET /api/v1/reports/by-flow）：按发起量倒序，最多 20 条。
 * passedCount / avgSeconds 是聚合中间值，不对外暴露，服务层据此计算 passRate / avgDurationSeconds。
 */
@Data
public class ReportByFlowVO implements Serializable {

    private static final long serialVersionUID = 1L;

    private String flowCode;

    private String flowName;

    private Long startCount;

    /** 通过率，0 ~ 1，保留 4 位小数。 */
    private Double passRate;

    private Long avgDurationSeconds;

    @JsonIgnore
    private Long passedCount;

    @JsonIgnore
    private Double avgSeconds;
}
