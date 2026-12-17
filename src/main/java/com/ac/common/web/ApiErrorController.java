package com.ac.common.web;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.web.servlet.error.ErrorController;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import javax.servlet.RequestDispatcher;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

/**
 * 统一错误页（FIND-4）：把容器层的 /error 转发改成统一响应体 {code,msg,data,traceId}。
 *
 * <p>边界：</p>
 * 1) 只接管 /error；静态资源命中时仍由 ResourceHttpRequestHandler 直接返回 200，不经过这里；
 * 2) /error 自身由本方法处理，不会再被转发，避免递归；
 * 3) HTTP 状态码保留容器原值（404 / 5xx），业务码放在 body.code，前端按 body.code 分流；
 * 4) traceId 复用请求上下文 / 请求头，ERROR 派发下 TraceIdFilter 不生效也不会串号。</p>
 */
@RestController
public class ApiErrorController implements ErrorController {

    private static final Logger log = LoggerFactory.getLogger(ApiErrorController.class);
    private static final int DEFAULT_STATUS = 404;

    @RequestMapping("/error")
    public Result<Void> error(HttpServletRequest request, HttpServletResponse response) {
        int status = resolveStatus(request);
        String uri = String.valueOf(request.getAttribute(RequestDispatcher.ERROR_REQUEST_URI));

        String outerTraceId = TraceIdContext.get();
        boolean createdHere = false;
        if (outerTraceId == null || outerTraceId.trim().isEmpty()) {
            String fromHeader = request.getHeader(TraceIdContext.HEADER);
            if (fromHeader != null && !fromHeader.trim().isEmpty() && fromHeader.length() <= TraceIdContext.MAX_LENGTH) {
                outerTraceId = fromHeader.trim();
            } else {
                outerTraceId = TraceIdContext.newTraceId();
            }
            TraceIdContext.set(outerTraceId);
            createdHere = true;
        }
        final String traceId = outerTraceId;
        try {
            response.setStatus(status);
            response.setCharacterEncoding("UTF-8");
            response.setHeader(TraceIdContext.HEADER, traceId);
            if (status >= 400) {
                log.warn("[http-{}] {} {}（统一响应 40400）", status, request.getMethod(), uri);
            }
            Result<Void> result = build(status);
            result.setTraceId(traceId);
            return result;
        } finally {
            if (createdHere) {
                // 与 TraceIdFilter 一致：ERROR 派发没有 afterCompletion，用完必须清掉线程上下文
                TraceIdContext.clear();
            }
        }
    }

    /** 容器状态码 → 统一业务码（契约见 README「接口约定」）。 */
    private Result<Void> build(int status) {
        if (status == 404) {
            return Result.fail(ResultCode.NOT_FOUND);
        }
        if (status >= 500) {
            return Result.fail(ResultCode.INTERNAL_ERROR);
        }
        if (status >= 400) {
            return Result.fail(ResultCode.PARAM_INVALID);
        }
        return Result.fail(ResultCode.INTERNAL_ERROR);
    }

    private int resolveStatus(HttpServletRequest request) {
        Object attr = request.getAttribute(RequestDispatcher.ERROR_STATUS_CODE);
        if (attr instanceof Integer) {
            int status = ((Integer) attr).intValue();
            return status > 0 ? status : DEFAULT_STATUS;
        }
        // 直接访问 /error（没有容器错误属性）按「资源不存在」处理，不返回 999
        return DEFAULT_STATUS;
    }
}
