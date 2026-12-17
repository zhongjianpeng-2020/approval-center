package com.ac.common.security;

import com.ac.common.util.PasswordUtils;
import org.springframework.stereotype.Component;

/**
 * 口令服务：PBKDF2-HMAC-SHA256(10000 轮, 32 字节)，与 data.sql 内摘要算法一致。
 */
@Component
public class PasswordService {

    public String randomSalt() {
        return PasswordUtils.randomSalt();
    }

    public String encode(String rawPassword, String saltHex) {
        return PasswordUtils.hash(rawPassword, saltHex);
    }

    public boolean matches(String rawPassword, String saltHex, String digestHex) {
        if (rawPassword == null || saltHex == null || digestHex == null) {
            return false;
        }
        return PasswordUtils.matches(rawPassword, saltHex, digestHex);
    }
}
