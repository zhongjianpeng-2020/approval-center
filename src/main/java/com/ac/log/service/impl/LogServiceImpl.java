package com.ac.log.service.impl;

import com.ac.common.util.DateTimeUtils;
import com.ac.common.util.PageUtils;
import com.ac.common.web.PageResult;
import com.ac.log.dto.LogQuery;
import com.ac.log.dto.LoginLogVO;
import com.ac.log.dto.OperLogVO;
import com.ac.log.entity.SysLogLogin;
import com.ac.log.entity.SysLogOper;
import com.ac.log.mapper.SysLogLoginMapper;
import com.ac.log.mapper.SysLogOperMapper;
import com.ac.log.service.LogService;
import com.ac.log.util.LogWebUtils;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import javax.servlet.http.HttpServletRequest;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 日志服务实现（FR-SYS-05）。
 *
 * <p>写入 best-effort：任何异常只打 WARN，绝不影响登录 / 业务接口的成功与否。</p>
 * <p>查询约定：登录日志 username 模糊匹配；操作日志 operator 模糊匹配 operator_name、module 模糊匹配、
 * keyword 对 uri 或 request_params 模糊匹配（OR）；时间范围：startTime 含、endTime 含，
 * 仅日期时 startTime 按 00:00:00、endTime 按当日 23:59:59 补齐（实现上按 &lt; 次日 00:00:00 查询）。</p>
 */
@Service
public class LogServiceImpl implements LogService {

    private static final Logger log = LoggerFactory.getLogger(LogServiceImpl.class);

    private static final int MAX_PARAM_LENGTH = 2000;
    private static final int MAX_URI_LENGTH = 200;
    private static final int MAX_EXPORT_ROWS = 10000;
    private static final int DEFAULT_RETENTION_DAYS = 180;
    private static final int USERNAME_MAX = 50;
    private static final int IP_MAX = 64;
    private static final int UA_MAX = 255;
    private static final int RESULT_MESSAGE_MAX = 200;

    private final SysLogLoginMapper sysLogLoginMapper;
    private final SysLogOperMapper sysLogOperMapper;

    public LogServiceImpl(SysLogLoginMapper sysLogLoginMapper, SysLogOperMapper sysLogOperMapper) {
        this.sysLogLoginMapper = sysLogLoginMapper;
        this.sysLogOperMapper = sysLogOperMapper;
    }

    // ==================== 写入（best-effort） ====================

    @Override
    public void recordLogin(String username, Long userId, boolean success, String message) {
        try {
            SysLogLogin row = new SysLogLogin();
            row.setUsername(cut(LogWebUtils.trimToNull(username), USERNAME_MAX));
            row.setUserId(userId);
            HttpServletRequest request = currentRequest();
            row.setIp(cut(LogWebUtils.clientIp(request), IP_MAX));
            row.setUserAgent(cut(LogWebUtils.userAgent(request), UA_MAX));
            row.setResult(Integer.valueOf(success ? 1 : 0));
            row.setMessage(cut(message, RESULT_MESSAGE_MAX));
            row.setLoginTime(LocalDateTime.now());
            sysLogLoginMapper.insert(row);
        } catch (Throwable t) {
            log.warn("[log] 写入登录日志失败 username={}：{}", username, t.getMessage());
        }
    }

    @Override
    public void recordOper(SysLogOper row) {
        if (row == null) {
            return;
        }
        try {
            sysLogOperMapper.insert(row);
        } catch (Throwable t) {
            log.warn("[log] 写入操作日志失败 uri={}：{}", row.getUri(), t.getMessage());
        }
    }

    // ==================== 查询 ====================

    @Override
    public PageResult<LoginLogVO> pageLogin(LogQuery query) {
        LogQuery condition = query == null ? new LogQuery() : query;
        Page<SysLogLogin> page = PageUtils.page(condition.getPageNum(), condition.getPageSize());
        IPage<SysLogLogin> result = sysLogLoginMapper.selectPage(page, loginWrapper(condition));
        List<LoginLogVO> list = new ArrayList<LoginLogVO>();
        for (SysLogLogin row : result.getRecords()) {
            list.add(toLoginVO(row));
        }
        return new PageResult<LoginLogVO>(list, result.getTotal(), result.getCurrent(), result.getSize());
    }

    @Override
    public PageResult<OperLogVO> pageOper(LogQuery query) {
        LogQuery condition = query == null ? new LogQuery() : query;
        Page<SysLogOper> page = PageUtils.page(condition.getPageNum(), condition.getPageSize());
        IPage<SysLogOper> result = sysLogOperMapper.selectPage(page, operWrapper(condition));
        List<OperLogVO> list = new ArrayList<OperLogVO>();
        for (SysLogOper row : result.getRecords()) {
            list.add(toOperVO(row));
        }
        return new PageResult<OperLogVO>(list, result.getTotal(), result.getCurrent(), result.getSize());
    }

    // ==================== 导出（CSV，带 BOM） ====================

    @Override
    public String exportLoginCsv(LogQuery query) {
        LogQuery condition = query == null ? new LogQuery() : query;
        QueryWrapper<SysLogLogin> wrapper = loginWrapper(condition);
        wrapper.last("LIMIT " + MAX_EXPORT_ROWS);
        List<SysLogLogin> rows = sysLogLoginMapper.selectList(wrapper);
        StringBuilder sb = new StringBuilder(1024 + rows.size() * 128);
        sb.append('\uFEFF');
        sb.append("ID,账号,用户ID,IP,终端,结果,说明,登录时间\r\n");
        for (SysLogLogin row : rows) {
            sb.append(csv(row.getId())).append(',')
                    .append(csv(row.getUsername())).append(',')
                    .append(csv(row.getUserId())).append(',')
                    .append(csv(row.getIp())).append(',')
                    .append(csv(row.getUserAgent())).append(',')
                    .append(csv(row.getResult())).append(',')
                    .append(csv(row.getMessage())).append(',')
                    .append(csv(DateTimeUtils.format(row.getLoginTime()))).append("\r\n");
        }
        return sb.toString();
    }

    @Override
    public String exportOperCsv(LogQuery query) {
        LogQuery condition = query == null ? new LogQuery() : query;
        QueryWrapper<SysLogOper> wrapper = operWrapper(condition);
        wrapper.last("LIMIT " + MAX_EXPORT_ROWS);
        List<SysLogOper> rows = sysLogOperMapper.selectList(wrapper);
        StringBuilder sb = new StringBuilder(2048 + rows.size() * 256);
        sb.append('\uFEFF');
        sb.append("ID,模块,操作,方法,URI,请求参数,HTTP状态,结果码,耗时(ms),操作人ID,操作人,IP,TraceId,时间\r\n");
        for (SysLogOper row : rows) {
            sb.append(csv(row.getId())).append(',')
                    .append(csv(row.getModule())).append(',')
                    .append(csv(row.getAction())).append(',')
                    .append(csv(row.getMethod())).append(',')
                    .append(csv(row.getUri())).append(',')
                    .append(csv(row.getRequestParams())).append(',')
                    .append(csv(row.getHttpStatus())).append(',')
                    .append(csv(row.getResultCode())).append(',')
                    .append(csv(row.getCostMs())).append(',')
                    .append(csv(row.getOperatorId())).append(',')
                    .append(csv(row.getOperatorName())).append(',')
                    .append(csv(row.getIp())).append(',')
                    .append(csv(row.getTraceId())).append(',')
                    .append(csv(DateTimeUtils.format(row.getCreatedTime()))).append("\r\n");
        }
        return sb.toString();
    }

    // ==================== 保留期清理 ====================

    @Override
    public int cleanExpired(int retentionDays) {
        int days = retentionDays <= 0 ? DEFAULT_RETENTION_DAYS : retentionDays;
        LocalDateTime cutoff = LocalDateTime.now().minusDays(days);
        int loginRows = 0;
        int operRows = 0;
        try {
            loginRows = sysLogLoginMapper.deleteBefore(cutoff);
        } catch (Throwable t) {
            log.warn("[log] 清理过期登录日志失败 cutoff={}：{}", cutoff, t.getMessage());
        }
        try {
            operRows = sysLogOperMapper.deleteBefore(cutoff);
        } catch (Throwable t) {
            log.warn("[log] 清理过期操作日志失败 cutoff={}：{}", cutoff, t.getMessage());
        }
        log.info("[log] 过期日志清理完成 retentionDays={} cutoff={} loginRows={} operRows={}",
                days, cutoff, loginRows, operRows);
        return loginRows + operRows;
    }

    // ==================== 内部方法 ====================

    private QueryWrapper<SysLogLogin> loginWrapper(LogQuery condition) {
        QueryWrapper<SysLogLogin> wrapper = new QueryWrapper<SysLogLogin>();
        String username = LogWebUtils.trimToNull(condition.getUsername());
        if (username != null) {
            wrapper.like("username", username);
        }
        LocalDateTime start = DateTimeUtils.parseFlexible(condition.getStartTime(), "startTime");
        LocalDateTime endExclusive = parseEndExclusive(condition.getEndTime(), "endTime");
        if (start != null) {
            wrapper.ge("login_time", start);
        }
        if (endExclusive != null) {
            wrapper.lt("login_time", endExclusive);
        }
        wrapper.orderByDesc("login_time", "id");
        return wrapper;
    }

    private QueryWrapper<SysLogOper> operWrapper(LogQuery condition) {
        QueryWrapper<SysLogOper> wrapper = new QueryWrapper<SysLogOper>();
        String operator = LogWebUtils.trimToNull(condition.getOperator());
        if (operator != null) {
            wrapper.like("operator_name", operator);
        }
        String module = LogWebUtils.trimToNull(condition.getModule());
        if (module != null) {
            wrapper.like("module", module);
        }
        String keyword = LogWebUtils.trimToNull(condition.getKeyword());
        if (keyword != null) {
            final String kw = keyword;
            wrapper.and(w -> w.like("uri", kw).or().like("request_params", kw));
        }
        LocalDateTime start = DateTimeUtils.parseFlexible(condition.getStartTime(), "startTime");
        LocalDateTime endExclusive = parseEndExclusive(condition.getEndTime(), "endTime");
        if (start != null) {
            wrapper.ge("created_time", start);
        }
        if (endExclusive != null) {
            wrapper.lt("created_time", endExclusive);
        }
        wrapper.orderByDesc("created_time", "id");
        return wrapper;
    }

    /**
     * endTime 的上界（开区间）：仅日期 → 次日 00:00:00；精确到分钟 → +1 分钟；精确到秒 → +1 秒。
     * 这样「按天补齐」时当日 23:59:59.xxx 的记录也能命中，精确到秒时该秒内的记录也能命中。
     */
    private LocalDateTime parseEndExclusive(String value, String label) {
        if (value == null || value.trim().isEmpty()) {
            return null;
        }
        String text = value.trim();
        LocalDateTime parsed = DateTimeUtils.parseFlexible(value, label);
        if (text.length() <= 10) {
            return parsed.plusDays(1);
        }
        if (text.length() <= 16) {
            return parsed.plusMinutes(1);
        }
        return parsed.plusSeconds(1);
    }

    private LoginLogVO toLoginVO(SysLogLogin row) {
        LoginLogVO vo = new LoginLogVO();
        vo.setId(row.getId());
        vo.setUsername(row.getUsername());
        vo.setUserId(row.getUserId());
        vo.setIp(row.getIp());
        vo.setUserAgent(row.getUserAgent());
        vo.setResult(row.getResult());
        vo.setMessage(row.getMessage());
        vo.setLoginTime(row.getLoginTime());
        return vo;
    }

    private OperLogVO toOperVO(SysLogOper row) {
        OperLogVO vo = new OperLogVO();
        vo.setId(row.getId());
        vo.setModule(row.getModule());
        vo.setAction(row.getAction());
        vo.setMethod(row.getMethod());
        vo.setUri(row.getUri());
        vo.setRequestParams(row.getRequestParams());
        vo.setHttpStatus(row.getHttpStatus());
        vo.setCostMs(row.getCostMs());
        vo.setOperatorId(row.getOperatorId());
        vo.setOperatorName(row.getOperatorName());
        vo.setIp(row.getIp());
        vo.setTraceId(row.getTraceId());
        vo.setCreatedTime(row.getCreatedTime());
        return vo;
    }

    /** CSV 字段转义：含逗号、双引号、换行时整体用双引号包裹，内部双引号翻倍。 */
    private String csv(Object value) {
        if (value == null) {
            return "";
        }
        String text = String.valueOf(value);
        boolean needQuote = text.indexOf(',') >= 0 || text.indexOf('"') >= 0
                || text.indexOf('\n') >= 0 || text.indexOf('\r') >= 0;
        if (!needQuote) {
            return text;
        }
        return "\"" + text.replace("\"", "\"\"") + "\"";
    }

    private HttpServletRequest currentRequest() {
        RequestAttributes attributes = RequestContextHolder.getRequestAttributes();
        if (attributes instanceof ServletRequestAttributes) {
            return ((ServletRequestAttributes) attributes).getRequest();
        }
        return null;
    }

    private String cut(String value, int maxLength) {
        if (value == null) {
            return null;
        }
        return value.length() <= maxLength ? value : value.substring(0, maxLength);
    }
}
