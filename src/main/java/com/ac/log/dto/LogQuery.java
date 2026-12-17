package com.ac.log.dto;

import lombok.Data;

import java.io.Serializable;

/**
 * 日志查询条件（GET /api/v1/logs/login、/logs/oper 及其导出接口共用，@ModelAttribute 绑定）：
 * - username：登录日志按账号模糊匹配（LIKE %username%）；
 * - operator：操作日志按操作人姓名模糊匹配（LIKE %operator%）；
 * - module：操作日志按模块模糊匹配（LIKE %module%，如「角色」命中「角色管理」）；
 * - keyword：操作日志对 uri、request_params 模糊匹配（OR）；
 * - startTime / endTime：yyyy-MM-dd HH:mm:ss、yyyy-MM-dd HH:mm、ISO（T 分隔）或仅日期；
 *   仅日期时 startTime 按当日 00:00:00、endTime 按当日 23:59:59（按天补齐）；解析失败 → 40001。
 */
@Data
public class LogQuery implements Serializable {

    private static final long serialVersionUID = 1L;

    private String username;

    private String operator;

    private String module;

    private String keyword;

    private String startTime;

    private String endTime;

    private Long pageNum;

    private Long pageSize;
}
