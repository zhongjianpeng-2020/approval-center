package com.ac.report.controller;

import com.ac.common.security.RequirePerm;
import com.ac.common.web.Result;
import com.ac.report.dto.ReportByDeptVO;
import com.ac.report.dto.ReportByFlowVO;
import com.ac.report.dto.ReportByUserVO;
import com.ac.report.dto.ReportNodeCostVO;
import com.ac.report.dto.ReportOverviewVO;
import com.ac.report.dto.ReportTrendVO;
import com.ac.report.service.ReportService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 统计报表接口（需求 4.9.3 / FR-RPT-03，路径与响应字段与前端逐字对齐）。
 *
 * <p>鉴权：全部 GET 接口都挂在 /api/** 下，由 AuthInterceptor 统一要求登录；
 * 只有 by-user（个人工作量）额外标注 @RequirePerm("system:user:list")，普通员工访问返回 40300，
 * 其余 5 个接口任何登录用户均可访问。</p>
 */
@RestController
@RequestMapping("/api/v1/reports")
public class ReportController {

    private final ReportService reportService;

    public ReportController(ReportService reportService) {
        this.reportService = reportService;
    }

    /** 审批概览。 */
    @GetMapping("/overview")
    public Result<ReportOverviewVO> overview() {
        return Result.ok(reportService.overview());
    }

    /** 趋势统计：默认最近 14 天，按日补齐缺数据日期。 */
    @GetMapping("/trend")
    public Result<List<ReportTrendVO>> trend(
            @RequestParam(value = "startDate", required = false) String startDate,
            @RequestParam(value = "endDate", required = false) String endDate) {
        return Result.ok(reportService.trend(startDate, endDate));
    }

    /** 模板排行：按发起量倒序，最多 20 条。 */
    @GetMapping("/by-flow")
    public Result<List<ReportByFlowVO>> byFlow(
            @RequestParam(value = "startDate", required = false) String startDate,
            @RequestParam(value = "endDate", required = false) String endDate) {
        return Result.ok(reportService.byFlow(startDate, endDate));
    }

    /** 部门对比：发起量 / 平均耗时 / 超时率。 */
    @GetMapping("/by-dept")
    public Result<List<ReportByDeptVO>> byDept(
            @RequestParam(value = "startDate", required = false) String startDate,
            @RequestParam(value = "endDate", required = false) String endDate) {
        return Result.ok(reportService.byDept(startDate, endDate));
    }

    /** 个人工作量：只给管理员（普通员工 40300）。 */
    @GetMapping("/by-user")
    @RequirePerm("system:user:list")
    public Result<List<ReportByUserVO>> byUser(
            @RequestParam(value = "startDate", required = false) String startDate,
            @RequestParam(value = "endDate", required = false) String endDate) {
        return Result.ok(reportService.byUser(startDate, endDate));
    }

    /** 节点卡点分析：按平均停留时长倒序前 10。 */
    @GetMapping("/node-cost")
    public Result<List<ReportNodeCostVO>> nodeCost(
            @RequestParam(value = "startDate", required = false) String startDate,
            @RequestParam(value = "endDate", required = false) String endDate) {
        return Result.ok(reportService.nodeCost(startDate, endDate));
    }
}
