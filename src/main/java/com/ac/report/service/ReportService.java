package com.ac.report.service;

import com.ac.report.dto.ReportByDeptVO;
import com.ac.report.dto.ReportByFlowVO;
import com.ac.report.dto.ReportByUserVO;
import com.ac.report.dto.ReportNodeCostVO;
import com.ac.report.dto.ReportOverviewVO;
import com.ac.report.dto.ReportTrendVO;

import java.util.List;

/**
 * 统计报表服务（需求 4.9.3）：所有接口只读，不新增统计宽表，直接查明细聚合并遵守索引过滤。
 * startDate / endDate 均为可选的 yyyy-MM-dd；缺省区间见各方法说明，非法参数抛 40001。
 */
public interface ReportService {

    /** 审批概览：今日发起、当前待办、今日已办、近 30 天通过率、平均处理时长、当前超时任务数。 */
    ReportOverviewVO overview();

    /** 趋势：默认最近 14 天，按日聚合并补齐缺数据日期。 */
    List<ReportTrendVO> trend(String startDate, String endDate);

    /** 模板排行：默认最近 30 天，按发起量倒序，最多 20 条。 */
    List<ReportByFlowVO> byFlow(String startDate, String endDate);

    /** 部门对比：默认最近 30 天，按发起量倒序。 */
    List<ReportByDeptVO> byDept(String startDate, String endDate);

    /** 个人工作量：默认最近 30 天，仅管理员可用。 */
    List<ReportByUserVO> byUser(String startDate, String endDate);

    /** 节点卡点：默认最近 30 天，按平均停留时长倒序前 10。 */
    List<ReportNodeCostVO> nodeCost(String startDate, String endDate);
}
