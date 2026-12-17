package com.ac.report.dto;

import lombok.Data;

import java.io.Serializable;

/**
 * 审批概览响应（需求 4.9.3 第 1 条，GET /api/v1/reports/overview）。
 *
 * <p>口径（与前端逐字对齐）：</p>
 * 1) todayStart 今日发起：flow_instance.start_time 落在今天的实例数；
 * 2) todoCount 当前待办：flow_task.task_status = 0 的全局条数；
 * 3) doneToday 今日已办：flow_task.handle_time 落在今天且 task_status ∈ {1,2,3,4}（同意/拒绝/转办/退回）；
 * 4) passRate 近 30 天通过率：近 30 天已结束实例（status ∈ {2,3}）里 status = 2 的占比，0 ~ 1，保留 4 位小数；
 * 5) avgDurationSeconds 近 30 天已通过实例的平均耗时（flow_instance.duration_seconds）；
 * 6) timeoutCount 当前超时未处理任务数：task_status = 0 且 due_time 已过。
 */
@Data
public class ReportOverviewVO implements Serializable {

    private static final long serialVersionUID = 1L;

    private Long todayStart;

    private Long todoCount;

    private Long doneToday;

    private Double passRate;

    private Long avgDurationSeconds;

    private Long timeoutCount;
}
