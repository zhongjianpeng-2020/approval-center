package com.ac.common.security;

import com.ac.common.web.Result;
import com.ac.common.web.ResultCode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.lang.reflect.Method;

/**
 * 鉴权拦截器（BE-03）：
 * 1) 解析 Authorization: Bearer &lt;token&gt;，无 token / 签名错 / 过期 → 40100；
 * 2) 账号已删除或已停用 → 40102；
 * 3) 解析 @RequirePerm（方法优先，其次类），缺少权限标识 → 40300（"*" 通配直接放行）；
 * 4) 写入 UserContext，afterCompletion 必须清理，防止线程复用串号。
 */
@Component
public class AuthInterceptor implements HandlerInterceptor {

    private static final Logger log = LoggerFactory.getLogger(AuthInterceptor.class);
    private static final String BEARER = "bearer ";

    private final TokenService tokenService;
    private final LoginUserService loginUserService;
    private final ObjectMapper objectMapper;

    public AuthInterceptor(TokenService tokenService, LoginUserService loginUserService, ObjectMapper objectMapper) {
        this.tokenService = tokenService;
        this.loginUserService = loginUserService;
        this.objectMapper = objectMapper;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws IOException {
        if ("OPTIONS".equalsIgnoreCase(request.getMethod())) {
            return true;
        }
        if (!(handler instanceof HandlerMethod)) {
            return true;
        }
        String header = request.getHeader("Authorization");
        String token = stripBearer(header);
        if (token == null || token.isEmpty()) {
            log.warn("[auth] 缺少令牌 {} {}", request.getMethod(), request.getRequestURI());
            return writeError(response, ResultCode.UNAUTHORIZED);
        }
        TokenService.TokenPayload payload;
        try {
            payload = tokenService.parse(token);
        } catch (Exception e) {
            log.warn("[auth] 令牌无效 {} {}: {}", request.getMethod(), request.getRequestURI(), e.getMessage());
            return writeError(response, ResultCode.UNAUTHORIZED);
        }
        CurrentUser currentUser = loginUserService.loadByUserId(payload.getUserId());
        if (currentUser == null) {
            log.warn("[auth] 账号已停用或已删除 userId={}", payload.getUserId());
            return writeError(response, ResultCode.ACCOUNT_DISABLED);
        }
        UserContext.set(currentUser);

        HandlerMethod handlerMethod = (HandlerMethod) handler;
        RequirePerm requirePerm = resolveAnnotation(handlerMethod);
        if (requirePerm != null) {
            String[] required = requirePerm.value();
            for (String perm : required) {
                if (currentUser.hasPerm(perm)) {
                    return true;
                }
            }
            if (required.length > 0) {
                log.warn("[auth] 无权限 userId={} required={} uri={}", currentUser.getId(),
                        String.join(",", required), request.getRequestURI());
                return writeError(response, ResultCode.FORBIDDEN);
            }
        }
        return true;
    }

    @Override
    public void afterCompletion(HttpServletRequest request, HttpServletResponse response, Object handler, Exception ex) {
        // 必须清理：Tomcat 线程池会复用线程，残留用户会导致越权与审计字段错误
        UserContext.clear();
    }

    private RequirePerm resolveAnnotation(HandlerMethod handlerMethod) {
        Method method = handlerMethod.getMethod();
        RequirePerm annotation = method.getAnnotation(RequirePerm.class);
        if (annotation == null) {
            annotation = handlerMethod.getBeanType().getAnnotation(RequirePerm.class);
        }
        return annotation;
    }

    private String stripBearer(String header) {
        if (header == null) {
            return null;
        }
        String value = header.trim();
        if (value.toLowerCase().startsWith(BEARER)) {
            return value.substring(BEARER.length()).trim();
        }
        return value;
    }

    private boolean writeError(HttpServletResponse response, ResultCode resultCode) throws IOException {
        // 统一 HTTP 200 + 业务错误码（前端按 body.code 分流，PLAN 3.6）
        response.setStatus(HttpServletResponse.SC_OK);
        response.setCharacterEncoding("UTF-8");
        response.setContentType("application/json;charset=UTF-8");
        objectMapper.writeValue(response.getWriter(), Result.fail(resultCode));
        return false;
    }
}
