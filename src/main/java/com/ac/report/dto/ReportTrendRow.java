package com.ac.report.dto;

import lombok.Data;

import java.io.Serializable;

/**
 * 趋势聚合中间行（仅服务层内部使用，不对外序列化）。
 * statDate 直接取 SQL CAST(... AS DATE) 的字符串形态 yyyy-MM-dd，跨 H2 / MySQL 一致。
 */
@Data
public class ReportTrendRow implements Serializable {

    private static final long serialVersionUID = 1L;

    private String statDate;

    private Long countValue;

    private Double avgSeconds;
}
