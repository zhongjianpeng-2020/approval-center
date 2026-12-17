package com.ac.open.security;

import com.ac.common.web.BizException;
import com.ac.common.web.ResultCode;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Locale;

/**
 * 开放接口签名：HMAC-SHA256(app_secret, appKey + timestamp + nonce + 请求体原始字节)。
 * 1) timestamp 用请求头里的原始字符串（10 位秒 / 13 位毫秒），不做归一化，避免双方算法不一致；
 * 2) GET 无请求体时 body 为空串（空字节数组），与签名字符串前缀直接拼接；
 * 3) 结果小写十六进制，比对使用 MessageDigest.isEqual（常量时间）。
 * 回调推送复用同一算法：X-App-Key + X-Timestamp + X-Nonce + 报文 JSON。
 */
@Component
public class OpenSignatureService {

    private static final String HMAC_ALGORITHM = "HmacSHA256";

    /**
     * 计算签名（小写十六进制）。
     */
    public String sign(String appSecret, String appKey, String timestamp, String nonce, byte[] body) {
        if (appSecret == null || appSecret.isEmpty()) {
            throw new BizException(ResultCode.INTERNAL_ERROR, "应用密钥为空，无法签名");
        }
        try {
            byte[] prefix = (nullToEmpty(appKey) + nullToEmpty(timestamp) + nullToEmpty(nonce))
                    .getBytes(StandardCharsets.UTF_8);
            int bodyLength = body == null ? 0 : body.length;
            byte[] canonical = new byte[prefix.length + bodyLength];
            System.arraycopy(prefix, 0, canonical, 0, prefix.length);
            if (bodyLength > 0) {
                System.arraycopy(body, 0, canonical, prefix.length, bodyLength);
            }
            Mac mac = Mac.getInstance(HMAC_ALGORITHM);
            mac.init(new SecretKeySpec(appSecret.getBytes(StandardCharsets.UTF_8), HMAC_ALGORITHM));
            return toHexLower(mac.doFinal(canonical));
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            throw new BizException(ResultCode.INTERNAL_ERROR, "开放接口签名失败");
        }
    }

    /**
     * 校验签名：常量时间比较，调用方签名字母大小写不敏感（统一转小写后比较）。
     */
    public boolean verify(String appSecret, String appKey, String timestamp, String nonce, byte[] body,
                          String signHeader) {
        if (signHeader == null || signHeader.trim().isEmpty()) {
            return false;
        }
        String expected = sign(appSecret, appKey, timestamp, nonce, body);
        byte[] expectedBytes = expected.getBytes(StandardCharsets.UTF_8);
        byte[] actualBytes = signHeader.trim().toLowerCase(Locale.ROOT).getBytes(StandardCharsets.UTF_8);
        return MessageDigest.isEqual(expectedBytes, actualBytes);
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    private static String toHexLower(byte[] bytes) {
        StringBuilder builder = new StringBuilder(bytes.length * 2);
        for (byte value : bytes) {
            int high = (value >> 4) & 0x0F;
            int low = value & 0x0F;
            builder.append((char) (high < 10 ? '0' + high : 'a' + high - 10));
            builder.append((char) (low < 10 ? '0' + low : 'a' + low - 10));
        }
        return builder.toString();
    }
}
