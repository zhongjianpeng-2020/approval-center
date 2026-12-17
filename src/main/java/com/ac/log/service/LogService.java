package com.ac.log.service;

import com.ac.common.web.PageResult;
import com.ac.log.dto.LogQuery;
import com.ac.log.dto.LoginLogVO;
import com.ac.log.dto.OperLogVO;
import com.ac.log.entity.SysLogOper;

/**
 * 日志服务（FR-SYS-05）：
 * 1) 写入：登录日志（成功/失败）、操作日志（写操作），全部 best-effort，写入失败只打 WARN 绝不影响业务；
 * 2) 查询：登录日志 / 操作日志分页，按时间倒序；
 * 3) 导出：CSV（UTF-8 带 BOM，最多 10000 条，字段做逗号/引号/换行转义）；
 * 4) 保留：清理 180 天前的登录 / 操作日志。
 */
public interface LogService {

    /** 写一条登录日志：自动从当前请求提取 IP 与 User-Agent；best-effort。 */
    void recordLogin(String username, Long userId, boolean success, String message);

    /** 写一条操作日志（由 OperLogInterceptor 组装）；best-effort。 */
    void recordOper(SysLogOper log);

    PageResult<LoginLogVO> pageLogin(LogQuery query);

    PageResult<OperLogVO> pageOper(LogQuery query);

    /** 登录日志 CSV 文本（含 BOM），最多 10000 条，忽略分页。 */
    String exportLoginCsv(LogQuery query);

    /** 操作日志 CSV 文本（含 BOM），最多 10000 条，忽略分页。 */
    String exportOperCsv(LogQuery query);

    /** 物理删除 retentionDays 天前的登录 / 操作日志，返回删除总行数。 */
    int cleanExpired(int retentionDays);
}
