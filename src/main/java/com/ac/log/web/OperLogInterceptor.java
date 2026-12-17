package com.ac.log.web;

import com.ac.common.security.CurrentUser;
import com.ac.common.security.UserContext;
import com.ac.common.web.TraceIdContext;
import com.ac.log.entity.SysLogOper;
import com.ac.log.service.LogService;
import com.ac.log.util.LogWebUtils;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.util.ContentCachingRequestWrapper;
import org.springframework.web.util.ContentCachingResponseWrapper;
import org.springframework.web.util.WebUtils;

import javax.servlet.ServletResponse;
import javax.servlet.ServletResponseWrapper;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.nio.charset.StandardCharsets;

/**
 * 操作日志采集拦截器（FR-SYS-05，替代 AOP 切面，不引入新依赖）：
 * - 挂载范围：/api/**（WebMvcConfig 注册在 AuthInterceptor 之后，preHandle 时 UserContext 已就绪）；
 * - 只记写操作：HTTP 方法非 GET、OPTIONS、HEAD；
 * - preHandle 记录开始时间；afterCompletion 组装模块 / 操作 / 方法 / URI / 请求参数（已脱敏）/ HTTP 状态 /
 *   业务响应码 / 耗时 / 操作人 / IP / traceId 并写 sys_log_oper；
 * - 请求体从 RequestCachingFilter 包装的 ContentCachingRequestWrapper 读取（JSON / form），multipart 不缓存只记 query；
 * - 响应业务码从 ContentCachingResponseWrapper 缓存的响应 JSON 解析（解析不到为 null）；
 * - 写日志 try/catch Throwable，绝不影响业务；被 AuthInterceptor 直接拦下的未登录 / 无权限请求不会进入本拦截器。
 */
@Component
public class OperLogInterceptor implements HandlerInterceptor {

    private static final Logger log = LoggerFactory.getLogger(OperLogInterceptor.class);
    private static final String ATTR_START_MILLIS = OperLogInterceptor.class.getName() + ".START_MILLIS";
    private static final int MAX_RESPONSE_BYTES = 1024 * 1024;

    private final LogService logService;
    private final ObjectMapper objectMapper;

    public OperLogInterceptor(LogService logService, ObjectMapper objectMapper) {
        this.logService = logService;
        this.objectMapper = objectMapper;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (!LogWebUtils.isWriteMethod(request.getMethod())) {
            return true;
        }
        request.setAttribute(ATTR_START_MILLIS, Long.valueOf(System.currentTimeMillis()));
        return true;
    }

    @Override
    public void afterCompletion(HttpServletRequest request, HttpServletResponse response, Object handler, Exception ex) {
        try {
            Object startAttr = request.getAttribute(ATTR_START_MILLIS);
            if (!(startAttr instanceof Long)) {
                return;
            }
            String method = request.getMethod();
            String query = request.getQueryString();
            String body = readCachedBody(request);
            SysLogOper row = new SysLogOper();
            String uri = request.getRequestURI();
            if (query != null && !query.isEmpty()) {
                uri = uri + "?" + query;
            }
            row.setUri(cut(LogWebUtils.maskSensitive(uri), 200));
            row.setModule(LogWebUtils.moduleOf(request.getRequestURI()));
            row.setAction(LogWebUtils.actionOf(method));
            row.setMethod(cut(method, 10));
            row.setRequestParams(LogWebUtils.buildRequestParams(query, body, 2000));
            row.setHttpStatus(Integer.valueOf(response.getStatus()));
            row.setResultCode(parseResultCode(response));
            long cost = System.currentTimeMillis() - ((Long) startAttr).longValue();
            row.setCostMs(Integer.valueOf(cost > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) Math.max(0L, cost)));
            CurrentUser user = UserContext.get();
            if (user != null) {
                row.setOperatorId(user.getId());
                String name = user.getRealName() != null && !user.getRealName().trim().isEmpty()
                        ? user.getRealName() : user.getUsername();
                row.setOperatorName(cut(name, 50));
            }
            row.setIp(cut(LogWebUtils.clientIp(request), 64));
            row.setTraceId(cut(TraceIdContext.getOrCreate(), 64));
            logService.recordOper(row);
        } catch (Throwable t) {
            log.warn("[log] 采集操作日志失败：{}", t.getMessage());
        }
    }

    private String readCachedBody(HttpServletRequest request) {
        ContentCachingRequestWrapper wrapper = WebUtils.getNativeRequest(request, ContentCachingRequestWrapper.class);
        if (wrapper == null) {
            return null;
        }
        byte[] bytes = wrapper.getContentAsByteArray();
        if (bytes == null || bytes.length == 0) {
            return null;
        }
        return new String(bytes, StandardCharsets.UTF_8);
    }

    private Integer parseResultCode(HttpServletResponse response) {
        try {
            ContentCachingResponseWrapper wrapper = unwrapResponse(response);
            if (wrapper == null) {
                return null;
            }
            byte[] body = wrapper.getContentAsByteArray();
            if (body == null || body.length == 0 || body.length > MAX_RESPONSE_BYTES) {
                return null;
            }
            String contentType = response.getContentType();
            if (contentType != null && !contentType.toLowerCase().contains("json")) {
                return null;
            }
            JsonNode root = objectMapper.readTree(body);
            if (root == null || !root.isObject()) {
                return null;
            }
            JsonNode code = root.get("code");
            return code != null && code.isNumber() ? Integer.valueOf(code.asInt()) : null;
        } catch (Exception e) {
            return null;
        }
    }

    private ContentCachingResponseWrapper unwrapResponse(HttpServletResponse response) {
        ServletResponse current = response;
        while (current instanceof ServletResponseWrapper) {
            if (current instanceof ContentCachingResponseWrapper) {
                return (ContentCachingResponseWrapper) current;
            }
            current = ((ServletResponseWrapper) current).getResponse();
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
