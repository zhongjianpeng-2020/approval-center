package com.ac.common.web;

import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import javax.servlet.FilterChain;
import javax.servlet.ServletException;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;

/**
 * traceId 过滤器：读取/生成 X-Trace-Id，写入响应头、MDC 与线程上下文。
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class TraceIdFilter extends OncePerRequestFilter {

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        String traceId = request.getHeader(TraceIdContext.HEADER);
        if (traceId == null || traceId.trim().isEmpty() || traceId.length() > TraceIdContext.MAX_LENGTH) {
            traceId = TraceIdContext.newTraceId();
        } else {
            traceId = traceId.trim();
        }
        TraceIdContext.set(traceId);
        MDC.put("traceId", traceId);
        response.setHeader(TraceIdContext.HEADER, traceId);
        try {
            filterChain.doFilter(request, response);
        } finally {
            TraceIdContext.clear();
            MDC.remove("traceId");
        }
    }
}
