package com.ac.report.dto;

import lombok.Data;

import java.io.Serializable;

/**
 * 近 30 天已结束实例的聚合中间行（仅服务层内部使用）：
 * 一次扫描同时得到通过数、已结束总数、已通过实例平均耗时，避免三次全表统计。
 */
@Data
public class ReportClosedStatRow implements Serializable {

    private static final long serialVersionUID = 1L;

    private Long passedCount;

    private Long closedCount;

    private Double avgSeconds;
}
