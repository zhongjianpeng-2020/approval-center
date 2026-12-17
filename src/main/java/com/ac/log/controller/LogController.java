package com.ac.log.controller;

import com.ac.common.security.RequirePerm;
import com.ac.common.web.PageResult;
import com.ac.common.web.Result;
import com.ac.log.dto.LogQuery;
import com.ac.log.dto.LoginLogVO;
import com.ac.log.dto.OperLogVO;
import com.ac.log.service.LogService;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;

/**
 * 日志查询与导出接口（FR-SYS-05，均要求 system:user:list 权限）：
 * 1) GET /api/v1/logs/login?username=&startTime=&endTime=&pageNum=&pageSize=
 *    → {list:[{id, username, userId, ip, userAgent, result, message, loginTime}], total, pageNum, pageSize}，
 *    按 login_time desc, id desc；
 * 2) GET /api/v1/logs/oper?operator=&module=&keyword=&startTime=&endTime=&pageNum=&pageSize=
 *    → {list:[{id, module, action, method, uri, requestParams, httpStatus, costMs, operatorId, operatorName, ip, traceId, createdTime}], total, ...}，
 *    按 created_time desc, id desc；operator 模糊匹配 operator_name，module 模糊匹配，keyword 模糊匹配 uri 或 request_params；
 * 3) GET /api/v1/logs/login/export、/logs/oper/export：同样筛选条件，忽略分页，
 *    返回 text/csv; charset=UTF-8（带 BOM），Content-Disposition 给出文件名 login-logs.csv / oper-logs.csv，最多 10000 条。
 */
@RestController
@RequestMapping("/api/v1/logs")
@RequirePerm("system:user:list")
public class LogController {

    private final LogService logService;

    public LogController(LogService logService) {
        this.logService = logService;
    }

    @GetMapping("/login")
    public Result<PageResult<LoginLogVO>> login(@ModelAttribute LogQuery query) {
        return Result.ok(logService.pageLogin(query));
    }

    @GetMapping("/oper")
    public Result<PageResult<OperLogVO>> oper(@ModelAttribute LogQuery query) {
        return Result.ok(logService.pageOper(query));
    }

    @GetMapping("/login/export")
    public ResponseEntity<byte[]> exportLogin(@ModelAttribute LogQuery query) {
        return csvResponse(logService.exportLoginCsv(query), "login-logs.csv");
    }

    @GetMapping("/oper/export")
    public ResponseEntity<byte[]> exportOper(@ModelAttribute LogQuery query) {
        return csvResponse(logService.exportOperCsv(query), "oper-logs.csv");
    }

    private ResponseEntity<byte[]> csvResponse(String csv, String fileName) {
        byte[] bytes = csv.getBytes(StandardCharsets.UTF_8);
        HttpHeaders headers = new HttpHeaders();
        headers.set(HttpHeaders.CONTENT_TYPE, "text/csv; charset=UTF-8");
        headers.set(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + fileName + "\"");
        headers.setContentLength(bytes.length);
        return new ResponseEntity<byte[]>(bytes, headers, HttpStatus.OK);
    }
}
