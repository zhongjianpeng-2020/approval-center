package com.ac.common.security;

import com.ac.common.web.BizException;
import com.ac.common.web.ResultCode;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 自签令牌（本机无 jjwt / spring-security，用 JDK 内置 HmacSHA256 实现，形如 JWT：header.payload.signature）。
 * 载荷只放 userId、username、iat（签发秒）、exp（过期秒）；有效期默认 2 小时（PLAN 3.4）。
 */
@Component
public class TokenService {

    private static final Logger log = LoggerFactory.getLogger(TokenService.class);
    private static final String HMAC_ALGORITHM = "HmacSHA256";
    /** FIND-2：代码内默认密钥只用于本地/演示，生产必须用环境变量 AC_TOKEN_SECRET 覆盖。 */
    private static final String DEFAULT_SECRET = "approval-center-v1-hmac-sha256-secret";
    private static final String HEADER_JSON = "{\"alg\":\"HS256\",\"typ\":\"JWT\"}";
    private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder DECODER = Base64.getUrlDecoder();

    private final ObjectMapper objectMapper;
    private final byte[] secret;
    private final long expireSeconds;

    public TokenService(ObjectMapper objectMapper, Environment environment,
                        @Value("${AC_TOKEN_SECRET:approval-center-v1-hmac-sha256-secret}") String secret,
                        @Value("${app.security.token-expire-seconds:7200}") long expireSeconds) {
        this.objectMapper = objectMapper;
        this.secret = secret.getBytes(StandardCharsets.UTF_8);
        this.expireSeconds = expireSeconds;
        boolean dev = environment != null && environment.acceptsProfiles(Profiles.of("dev"));
        if (DEFAULT_SECRET.equals(secret)) {
            if (dev) {
                log.info("[security] 令牌密钥取默认值（dev profile，允许）：请勿在生产沿用");
            } else {
                log.warn("[security] 令牌密钥未通过 AC_TOKEN_SECRET 环境变量配置，正在使用代码内默认值；"
                        + "生产环境必须覆盖该环境变量，否则令牌可被伪造");
            }
        }
    }

    public long getExpireSeconds() {
        return expireSeconds;
    }

    /**
     * 签发令牌：userId / username / iat / exp。
     */
    public String issue(Long userId, String username) {
        long now = System.currentTimeMillis() / 1000L;
        Map<String, Object> payload = new LinkedHashMap<String, Object>();
        payload.put("userId", userId);
        payload.put("username", username);
        payload.put("iat", now);
        payload.put("exp", now + expireSeconds);
        try {
            String header = ENCODER.encodeToString(HEADER_JSON.getBytes(StandardCharsets.UTF_8));
            String body = ENCODER.encodeToString(objectMapper.writeValueAsBytes(payload));
            String content = header + "." + body;
            return content + "." + ENCODER.encodeToString(sign(content));
        } catch (Exception e) {
            throw new BizException(ResultCode.INTERNAL_ERROR, "令牌签发失败");
        }
    }

    /**
     * 校验并解析令牌：签名错误 / 结构错误 / 已过期一律 40100。
     */
    public TokenPayload parse(String token) {
        if (token == null || token.trim().isEmpty()) {
            throw new BizException(ResultCode.UNAUTHORIZED);
        }
        String value = token.trim();
        String[] parts = value.split("\\.");
        if (parts.length != 3) {
            throw new BizException(ResultCode.UNAUTHORIZED);
        }
        String content = parts[0] + "." + parts[1];
        byte[] expected = sign(content);
        byte[] actual;
        try {
            actual = DECODER.decode(parts[2]);
        } catch (IllegalArgumentException e) {
            throw new BizException(ResultCode.UNAUTHORIZED);
        }
        if (!MessageDigest.isEqual(expected, actual)) {
            throw new BizException(ResultCode.UNAUTHORIZED);
        }
        try {
            JsonNode node = objectMapper.readTree(DECODER.decode(parts[1]));
            long exp = node.path("exp").asLong(0L);
            if (exp <= System.currentTimeMillis() / 1000L) {
                throw new BizException(ResultCode.UNAUTHORIZED);
            }
            TokenPayload payload = new TokenPayload();
            payload.setUserId(node.path("userId").asLong(0L));
            payload.setUsername(node.path("username").asText(""));
            payload.setIssuedAt(node.path("iat").asLong(0L));
            payload.setExpiresAt(exp);
            if (payload.getUserId() <= 0L) {
                throw new BizException(ResultCode.UNAUTHORIZED);
            }
            return payload;
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            throw new BizException(ResultCode.UNAUTHORIZED);
        }
    }

    private byte[] sign(String content) {
        try {
            Mac mac = Mac.getInstance(HMAC_ALGORITHM);
            mac.init(new SecretKeySpec(secret, HMAC_ALGORITHM));
            return mac.doFinal(content.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw new BizException(ResultCode.INTERNAL_ERROR, "令牌签名失败");
        }
    }

    /**
     * 令牌载荷。
     */
    public static class TokenPayload {

        private Long userId;
        private String username;
        private long issuedAt;
        private long expiresAt;

        public Long getUserId() {
            return userId;
        }

        public void setUserId(Long userId) {
            this.userId = userId;
        }

        public String getUsername() {
            return username;
        }

        public void setUsername(String username) {
            this.username = username;
        }

        public long getIssuedAt() {
            return issuedAt;
        }

        public void setIssuedAt(long issuedAt) {
            this.issuedAt = issuedAt;
        }

        public long getExpiresAt() {
            return expiresAt;
        }

        public void setExpiresAt(long expiresAt) {
            this.expiresAt = expiresAt;
        }
    }
}
