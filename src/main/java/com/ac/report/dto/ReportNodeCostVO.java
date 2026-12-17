package com.ac.report.dto;

import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.Data;

import java.io.Serializable;

/**
 * 节点卡点分析（需求 4.9.3 第 6 条，GET /api/v1/reports/node-cost）：
 * 各节点平均停留时长（handle_time - create_time），按 avgHours 倒序前 10。
 */
@Data
public class ReportNodeCostVO implements Serializable {

    private static final long serialVersionUID = 1L;

    private String nodeCode;

    private String nodeName;

    private Long handleCount;

    /** 平均停留小时数，保留 2 位小数。 */
    private Double avgHours;

    @JsonIgnore
    private Double avgSeconds;
}
