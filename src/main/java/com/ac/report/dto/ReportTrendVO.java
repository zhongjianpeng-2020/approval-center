package com.ac.report.dto;

import lombok.Data;

import java.io.Serializable;

/**
 * 趋势统计单日数据点（需求 4.9.3 第 2 条，GET /api/v1/reports/trend）。
 * date 固定 yyyy-MM-dd；区间内缺数据的日期由服务层补 0，保证折线图 X 轴连续。
 */
@Data
public class ReportTrendVO implements Serializable {

    private static final long serialVersionUID = 1L;

    /** 统计日期，yyyy-MM-dd。 */
    private String date;

    /** 当日发起量。 */
    private Long startCount;

    /** 当日完成量（已结束：通过/拒绝/撤回/终止）。 */
    private Long finishCount;

    /** 当日已完成实例的平均耗时（秒）。 */
    private Long avgDurationSeconds;
}
