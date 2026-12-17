package com.ac.open.security;

import com.ac.common.security.UserContext;
import com.ac.common.web.BizException;
import com.ac.common.web.Result;
import com.ac.common.web.ResultCode;
import com.ac.open.entity.OpenApp;
import com.ac.open.mapper.OpenAppMapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;

/**
 * 开放接口签名鉴权（只挂 /open/**）：X-App-Key / X-Timestamp / X-Nonce / X-Sign。
 * 校验顺序：请求头齐全 → appKey 存在 → 时间戳偏差 ≤5 分钟 → nonce 5 分钟内不重复
 * → 应用未停用（40300）→ HMAC-SHA256 签名一致（40100）。
 *
 * <p>请求体在拦截器里一次性读取并缓存在 request attribute 中，
 * 控制器通过 {@link #BODY_ATTRIBUTE} 取原始字节自行反序列化（不再使用 @RequestBody，
 * 避免 servlet 输入流被读两次）。</p>
 */
@Component
public class OpenAuthInterceptor implements HandlerInterceptor {

    private static final Logger log = LoggerFactory.getLogger(OpenAuthInterceptor.class);

    /** 原始请求体字节的 request attribute 名。 */
    public static final String BODY_ATTRIBUTE = "com.ac.open.rawBody";

    private static final long ALLOWED_SKEW_MS = 5L * 60L * 1000L;
    private static final int MAX_BODY_BYTES = 1024 * 1024;

    private final OpenAppMapper openAppMapper;
    private final OpenSignatureService signatureService;
    private final OpenNonceStore nonceStore;
    private final ObjectMapper objectMapper;

    public OpenAuthInterceptor(OpenAppMapper openAppMapper, OpenSignatureService signatureService,
                               OpenNonceStore nonceStore, ObjectMapper objectMapper) {
        this.openAppMapper = openAppMapper;
        this.signatureService = signatureService;
        this.nonceStore = nonceStore;
        this.objectMapper = objectMapper;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
            throws IOException {
        if ("OPTIONS".equalsIgnoreCase(request.getMethod())) {
            return true;
        }
        if (!(handler instanceof HandlerMethod)) {
            return true;
        }
        byte[] body;
        try {
            body = readBody(request);
        } catch (BizException e) {
            return writeError(response, e.getCode(), e.getMessage());
        }
        request.setAttribute(BODY_ATTRIBUTE, body);
        String appKey = header(request, "X-App-Key");
        String timestamp = header(request, "X-Timestamp");
        String nonce = header(request, "X-Nonce");
        String sign = header(request, "X-Sign");
        try {
            if (isBlank(appKey) || isBlank(timestamp) || isBlank(nonce) || isBlank(sign)) {
                throw unauthorized("缺少签名请求头：需要 X-App-Key / X-Timestamp / X-Nonce / X-Sign");
            }
            OpenApp app = openAppMapper.selectByAppKey(appKey);
            if (app == null) {
                throw unauthorized("appKey 不存在或应用已删除");
            }
            long requestTime = parseTimestamp(timestamp);
            long now = System.currentTimeMillis();
            if (Math.abs(now - requestTime) > ALLOWED_SKEW_MS) {
                throw unauthorized("时间戳偏差超过 5 分钟（X-Timestamp 需为 10 位秒或 13 位毫秒）");
            }
            if (!nonceStore.markIfAbsent(appKey, nonce)) {
                throw unauthorized("nonce 重复：5 分钟内同一 nonce 不允许重放");
            }
            if (app.getStatus() == null || app.getStatus().intValue() != 1) {
                log.warn("[open-auth] 应用已停用 appKey={} uri={}", appKey, request.getRequestURI());
                return writeError(response, ResultCode.FORBIDDEN.getCode(), "应用已停用（status=0），禁止调用开放接口");
            }
            if (!signatureService.verify(app.getAppSecret(), appKey, timestamp, nonce, body, sign)) {
                throw unauthorized("签名校验失败（HMAC-SHA256 不匹配）");
            }
            OpenAppContext.set(app);
            log.info("[open-auth] 签名通过 appKey={} uri={}", appKey, request.getRequestURI());
            return true;
        } catch (BizException e) {
            log.warn("[open-auth] 拒绝 {} {}：{}", request.getMethod(), request.getRequestURI(), e.getMessage());
            return writeError(response, e.getCode(), e.getMessage());
        }
    }

    @Override
    public void afterCompletion(HttpServletRequest request, HttpServletResponse response, Object handler, Exception ex) {
        OpenAppContext.clear();
        // /open/** 的控制器可能在实例服务里临时写入 UserContext，这里兜底清理，避免线程复用串号
        UserContext.clear();
    }

    /**
     * 读取原始请求体（最多 1MB）；GET 无 body 时返回空数组。
     */
    private byte[] readBody(HttpServletRequest request) {
        InputStream input = null;
        try {
            input = request.getInputStream();
        } catch (IOException e) {
            throw new BizException(ResultCode.PARAM_INVALID.getCode(), "参数校验失败：请求体读取失败");
        }
        if (input == null) {
            return new byte[0];
        }
        try {
            ByteArrayOutputStream output = new ByteArrayOutputStream(4096);
            byte[] buffer = new byte[4096];
            int total = 0;
            int read;
            while ((read = input.read(buffer)) != -1) {
                total += read;
                if (total > MAX_BODY_BYTES) {
                    throw new BizException(ResultCode.PARAM_INVALID.getCode(),
                            "参数校验失败：请求体超过 1MB");
                }
                output.write(buffer, 0, read);
            }
            return output.toByteArray();
        } catch (IOException e) {
            throw new BizException(ResultCode.PARAM_INVALID.getCode(), "参数校验失败：请求体读取失败");
        }
    }

    private long parseTimestamp(String timestamp) {
        String value = timestamp.trim();
        if (value.length() == 10) {
            return Long.parseLong(value) * 1000L;
        }
        if (value.length() == 13) {
            return Long.parseLong(value);
        }
        throw unauthorized("X-Timestamp 格式错误（应为 10 位秒或 13 位毫秒）");
    }

    private String header(HttpServletRequest request, String name) {
        String value = request.getHeader(name);
        return value == null ? null : value.trim();
    }

    private boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }

    private BizException unauthorized(String detail) {
        return new BizException(ResultCode.UNAUTHORIZED.getCode(), "未认证：" + detail);
    }

    private boolean writeError(HttpServletResponse response, int code, String msg) throws IOException {
        // 沿用项目约定：HTTP 200 + 统一 Result，业务码 40100/40300 由调用方按 body.code 分流
        response.setStatus(HttpServletResponse.SC_OK);
        response.setCharacterEncoding("UTF-8");
        response.setContentType("application/json;charset=UTF-8");
        objectMapper.writeValue(response.getWriter(), Result.fail(code, msg));
        return false;
    }
}
