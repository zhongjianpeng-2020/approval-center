package com.ac.log.web;

import com.ac.log.util.LogWebUtils;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.ContentCachingRequestWrapper;
import org.springframework.web.util.ContentCachingResponseWrapper;

import javax.servlet.FilterChain;
import javax.servlet.ServletException;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;

/**
 * 请求 / 响应缓存过滤器（只服务操作日志采集，不改变任何业务语义）：
 * - 仅对 /api/** 的写操作（非 GET/OPTIONS/HEAD）且非 multipart 的请求生效；
 * - 请求包装为 ContentCachingRequestWrapper：Controller 正常读取请求体，同时缓存已读字节供
 *   OperLogInterceptor.afterCompletion 读取并脱敏记录（不预读请求体，不影响 JSON 解析失败时的 40001 行为）；
 * - 响应包装为 ContentCachingResponseWrapper：缓存响应 JSON 供 afterCompletion 解析业务码 code，
 *   并在 finally 里 copyBodyToResponse() 把响应体原样写回客户端；
 * - GET（含日志导出）与 multipart 上传不包装，避免缓存大响应 / 大文件。
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class RequestCachingFilter extends OncePerRequestFilter {

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        if (!shouldWrap(request)) {
            filterChain.doFilter(request, response);
            return;
        }
        ContentCachingRequestWrapper requestWrapper = new ContentCachingRequestWrapper(request);
        ContentCachingResponseWrapper responseWrapper = new ContentCachingResponseWrapper(response);
        try {
            filterChain.doFilter(requestWrapper, responseWrapper);
        } finally {
            responseWrapper.copyBodyToResponse();
        }
    }

    private boolean shouldWrap(HttpServletRequest request) {
        if (!LogWebUtils.isWriteMethod(request.getMethod())) {
            return false;
        }
        String uri = request.getRequestURI();
        if (uri == null || !uri.startsWith("/api/")) {
            return false;
        }
        String contentType = request.getContentType();
        return contentType == null || !contentType.toLowerCase().startsWith("multipart/");
    }
}
