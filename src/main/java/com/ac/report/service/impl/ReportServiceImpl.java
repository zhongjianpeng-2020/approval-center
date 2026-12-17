package com.ac.report.service.impl;

import com.ac.common.security.UserContext;
import com.ac.common.web.BizException;
import com.ac.common.web.ResultCode;
import com.ac.report.dto.ReportByDeptVO;
import com.ac.report.dto.ReportByFlowVO;
import com.ac.report.dto.ReportByUserVO;
import com.ac.report.dto.ReportClosedStatRow;
import com.ac.report.dto.ReportNodeCostVO;
import com.ac.report.dto.ReportOverviewVO;
import com.ac.report.dto.ReportTrendRow;
import com.ac.report.dto.ReportTrendVO;
import com.ac.report.mapper.ReportMapper;
import com.ac.report.service.ReportService;
import com.ac.system.service.DataScope;
import com.ac.system.service.DataScopeService;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 统计报表实现（需求 4.9.3）。
 *
 * <p>实现要点：</p>
 * 1) 日期参数严格按 yyyy-MM-dd 解析（STRICT 解析器，2026-13-45 / 2026/12/15 一律 40001），
 *    start 大于 end 也是 40001；缺省区间：概览相关接口 30 天、趋势 14 天；
 * 2) 查询统一半开区间 [start 00:00:00, end + 1 天 00:00:00)，日边界不重复计数；
 * 3) 聚合下推到数据库（GROUP BY / AVG / LIMIT），应用层只做比率换算与缺失日期补 0，
 *    每个接口的 SQL 次数固定，没有任何按行 / 按部门的额外查询；
 * 4) 比率统一保留 4 位小数，秒数四舍五入取整，小时保留 2 位小数，避免前端拿到浮点长尾；
 * 5) 数据权限（需求 9.2）：每次请求解析一次当前用户的数据范围，非 ALL 时把
 *    「实例发起人 = 本人 / 实例所属部门 ∈ deptIds」作为可选过滤参数下推到 SQL；
 *    ALL（管理员或任一角色 data_scope=1）时不传任何范围参数，SQL 与改造前一致。
 */
@Service
public class ReportServiceImpl implements ReportService {

    /** 概览以外的报表默认区间天数（最近 30 天，含今天）。 */
    private static final int DEFAULT_RANGE_DAYS = 30;

    /** 趋势默认区间天数（最近 14 天）。 */
    private static final int TREND_DEFAULT_DAYS = 14;

    /** 趋势按日展开的上限：超过一年直接 40001，避免一次请求生成上千个数据点。 */
    private static final int MAX_RANGE_DAYS = 366;

    private static final DateTimeFormatter INPUT_DATE =
            DateTimeFormatter.ofPattern("uuuu-MM-dd").withResolverStyle(ResolverStyle.STRICT);

    private static final DateTimeFormatter OUTPUT_DATE = DateTimeFormatter.ISO_LOCAL_DATE;

    private final ReportMapper reportMapper;
    private final DataScopeService dataScopeService;

    public ReportServiceImpl(ReportMapper reportMapper, DataScopeService dataScopeService) {
        this.reportMapper = reportMapper;
        this.dataScopeService = dataScopeService;
    }

    @Override
    public ReportOverviewVO overview() {
        LocalDate today = LocalDate.now();
        LocalDateTime todayStart = today.atStartOfDay();
        LocalDateTime tomorrowStart = today.plusDays(1).atStartOfDay();
        // 近 30 天（含今天）已结束实例：口径与「近 30 天通过率」一致
        LocalDateTime since30 = today.minusDays(DEFAULT_RANGE_DAYS - 1L).atStartOfDay();
        ScopeFilter scope = scopeFilter();

        ReportOverviewVO vo = new ReportOverviewVO();
        vo.setTodayStart(Long.valueOf(reportMapper.countStarted(todayStart, tomorrowStart,
                scope.userId, scope.deptIds)));
        vo.setTodoCount(Long.valueOf(reportMapper.countTodo(scope.userId, scope.deptIds)));
        vo.setDoneToday(Long.valueOf(reportMapper.countDone(todayStart, tomorrowStart,
                scope.userId, scope.deptIds)));

        ReportClosedStatRow closed = reportMapper.selectClosedStat(since30, tomorrowStart,
                scope.userId, scope.deptIds);
        vo.setPassRate(rate(closed == null ? null : closed.getPassedCount(),
                closed == null || closed.getClosedCount() == null ? 0L : closed.getClosedCount().longValue()));
        vo.setAvgDurationSeconds(seconds(closed == null ? null : closed.getAvgSeconds()));
        vo.setTimeoutCount(Long.valueOf(reportMapper.countTimeoutPending(scope.userId, scope.deptIds)));
        return vo;
    }

    @Override
    public List<ReportTrendVO> trend(String startDate, String endDate) {
        DateRange range = resolveRange(startDate, endDate, TREND_DEFAULT_DAYS);
        ScopeFilter scope = scopeFilter();
        List<ReportTrendRow> startRows = reportMapper.trendStarts(range.startTime(), range.endExclusive(),
                scope.userId, scope.deptIds);
        List<ReportTrendRow> finishRows = reportMapper.trendFinishes(range.startTime(), range.endExclusive(),
                scope.userId, scope.deptIds);

        Map<String, ReportTrendRow> startByDate = new HashMap<String, ReportTrendRow>();
        for (ReportTrendRow row : startRows) {
            startByDate.put(row.getStatDate(), row);
        }
        Map<String, ReportTrendRow> finishByDate = new HashMap<String, ReportTrendRow>();
        for (ReportTrendRow row : finishRows) {
            finishByDate.put(row.getStatDate(), row);
        }

        // 区间内逐日展开：缺数据的日期补 0，保证折线图 X 轴连续
        List<ReportTrendVO> points = new ArrayList<ReportTrendVO>();
        for (LocalDate day = range.start; !day.isAfter(range.end); day = day.plusDays(1)) {
            String key = day.format(OUTPUT_DATE);
            ReportTrendRow startRow = startByDate.get(key);
            ReportTrendRow finishRow = finishByDate.get(key);
            ReportTrendVO vo = new ReportTrendVO();
            vo.setDate(key);
            vo.setStartCount(startRow == null || startRow.getCountValue() == null ? 0L : startRow.getCountValue());
            vo.setFinishCount(finishRow == null || finishRow.getCountValue() == null ? 0L : finishRow.getCountValue());
            vo.setAvgDurationSeconds(seconds(finishRow == null ? null : finishRow.getAvgSeconds()));
            points.add(vo);
        }
        return points;
    }

    @Override
    public List<ReportByFlowVO> byFlow(String startDate, String endDate) {
        DateRange range = resolveRange(startDate, endDate, DEFAULT_RANGE_DAYS);
        ScopeFilter scope = scopeFilter();
        List<ReportByFlowVO> rows = reportMapper.selectByFlow(range.startTime(), range.endExclusive(),
                scope.userId, scope.deptIds);
        for (ReportByFlowVO row : rows) {
            row.setPassRate(rate(row.getPassedCount(),
                    row.getStartCount() == null ? 0L : row.getStartCount().longValue()));
            row.setAvgDurationSeconds(seconds(row.getAvgSeconds()));
        }
        return rows;
    }

    @Override
    public List<ReportByDeptVO> byDept(String startDate, String endDate) {
        DateRange range = resolveRange(startDate, endDate, DEFAULT_RANGE_DAYS);
        ScopeFilter scope = scopeFilter();
        List<ReportByDeptVO> rows = reportMapper.selectDeptStarts(range.startTime(), range.endExclusive(),
                scope.userId, scope.deptIds);
        Map<Long, ReportByDeptVO> byDept = new LinkedHashMap<Long, ReportByDeptVO>();
        for (ReportByDeptVO row : rows) {
            row.setAvgDurationSeconds(seconds(row.getAvgSeconds()));
            row.setTaskCount(0L);
            row.setTimeoutCount(0L);
            row.setTimeoutRate(0.0D);
            byDept.put(row.getDeptId(), row);
        }
        // 超时率与发起量同一次区间过滤：第二次聚合一次取回全部部门，不做逐部门查询
        for (ReportByDeptVO timeoutRow : reportMapper.selectDeptTimeouts(range.startTime(), range.endExclusive(),
                scope.userId, scope.deptIds)) {
            ReportByDeptVO target = byDept.get(timeoutRow.getDeptId());
            if (target == null) {
                continue;
            }
            target.setTaskCount(timeoutRow.getTaskCount() == null ? 0L : timeoutRow.getTaskCount());
            target.setTimeoutCount(timeoutRow.getTimeoutCount() == null ? 0L : timeoutRow.getTimeoutCount());
        }
        for (ReportByDeptVO vo : byDept.values()) {
            vo.setTimeoutRate(rate(vo.getTimeoutCount(),
                    vo.getTaskCount() == null ? 0L : vo.getTaskCount().longValue()));
        }
        return new ArrayList<ReportByDeptVO>(byDept.values());
    }

    @Override
    public List<ReportByUserVO> byUser(String startDate, String endDate) {
        DateRange range = resolveRange(startDate, endDate, DEFAULT_RANGE_DAYS);
        ScopeFilter scope = scopeFilter();
        List<ReportByUserVO> rows = reportMapper.selectByUser(range.startTime(), range.endExclusive(),
                scope.userId, scope.deptIds);
        for (ReportByUserVO row : rows) {
            row.setAvgHandleSeconds(seconds(row.getAvgHandleSecondsRaw()));
            if (row.getTimeoutCount() == null) {
                row.setTimeoutCount(0L);
            }
        }
        return rows;
    }

    @Override
    public List<ReportNodeCostVO> nodeCost(String startDate, String endDate) {
        DateRange range = resolveRange(startDate, endDate, DEFAULT_RANGE_DAYS);
        ScopeFilter scope = scopeFilter();
        List<ReportNodeCostVO> rows = reportMapper.selectNodeCost(range.startTime(), range.endExclusive(),
                scope.userId, scope.deptIds);
        for (ReportNodeCostVO row : rows) {
            row.setAvgHours(hours(row.getAvgSeconds()));
        }
        return rows;
    }

    /**
     * 解析并校验查询区间。
     * start / end 都可缺省：全缺 → 最近 defaultDays 天；只缺 end → 今天为止；只缺 start → 从 end 往前推 defaultDays 天。
     */
    private DateRange resolveRange(String startDate, String endDate, int defaultDays) {
        LocalDate start = parseDate(startDate, "startDate");
        LocalDate end = parseDate(endDate, "endDate");
        if (end == null) {
            end = LocalDate.now();
        }
        if (start == null) {
            start = end.minusDays(defaultDays - 1L);
        }
        if (start.isAfter(end)) {
            throw paramInvalid("startDate 不能大于 endDate");
        }
        long days = ChronoUnit.DAYS.between(start, end) + 1L;
        if (days > MAX_RANGE_DAYS) {
            throw paramInvalid("统计区间不能超过 " + MAX_RANGE_DAYS + " 天");
        }
        return new DateRange(start, end);
    }

    /** 严格解析 yyyy-MM-dd：格式不符（含 2026-13-45、2026/12/15 等）一律 40001。 */
    private LocalDate parseDate(String raw, String field) {
        if (raw == null) {
            return null;
        }
        String value = raw.trim();
        if (value.isEmpty()) {
            return null;
        }
        try {
            return LocalDate.parse(value, INPUT_DATE);
        } catch (DateTimeParseException e) {
            throw paramInvalid(field + " 格式应为 yyyy-MM-dd");
        }
    }

    private BizException paramInvalid(String detail) {
        return new BizException(ResultCode.PARAM_INVALID, "参数校验失败：" + detail);
    }

    /** 比率：0 ~ 1，保留 4 位小数；分母为 0 时返回 0。 */
    private static double rate(Long numerator, long denominator) {
        if (denominator <= 0L) {
            return 0.0D;
        }
        long value = numerator == null ? 0L : numerator.longValue();
        return Math.round((double) value * 10000.0D / (double) denominator) / 10000.0D;
    }

    /** 平均秒数：NULL 记 0，四舍五入取整。 */
    private static Long seconds(Double avgSeconds) {
        if (avgSeconds == null) {
            return 0L;
        }
        return Math.round(avgSeconds.doubleValue());
    }

    /** 平均小时数：NULL 记 0，保留 2 位小数。 */
    private static Double hours(Double avgSeconds) {
        if (avgSeconds == null) {
            return 0.0D;
        }
        return Math.round(avgSeconds.doubleValue() / 3600.0D * 100.0D) / 100.0D;
    }

    /**
     * 当前请求的数据范围过滤参数：ALL 时 scopeUserId=null（SQL 不加范围条件）；
     * 非 ALL 时 scopeUserId=当前用户 id，scopeDeptIds=部门范围（为空则只按发起人过滤）。
     */
    private ScopeFilter scopeFilter() {
        DataScope scope = dataScopeService.current();
        if (scope.isAll()) {
            return new ScopeFilter(null, null);
        }
        List<Long> deptIds = new ArrayList<Long>(scope.deptIds());
        return new ScopeFilter(UserContext.getUserId(), deptIds.isEmpty() ? null : deptIds);
    }

    /** 可选范围过滤参数（透传给 ReportMapper 的 scopeUserId / scopeDeptIds）。 */
    private static final class ScopeFilter {

        private final Long userId;

        private final List<Long> deptIds;

        private ScopeFilter(Long userId, List<Long> deptIds) {
            this.userId = userId;
            this.deptIds = deptIds;
        }
    }

    /** 解析后的闭区间日期范围，查询时换算成半开时间区间。 */
    private static final class DateRange {

        private final LocalDate start;

        private final LocalDate end;

        private DateRange(LocalDate start, LocalDate end) {
            this.start = start;
            this.end = end;
        }

        private LocalDateTime startTime() {
            return start.atStartOfDay();
        }

        private LocalDateTime endExclusive() {
            return end.plusDays(1L).atStartOfDay();
        }
    }
}
