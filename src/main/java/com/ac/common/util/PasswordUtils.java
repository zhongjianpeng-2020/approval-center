package com.ac.common.util;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;

/**
 * 口令摘要工具（不引入第三方库）：PBKDF2-HMAC-SHA256，10000 轮，输出 256 bit（64 位小写 hex）。
 * 约定：salt 为 16 字节随机数的小写 hex 串（32 字符）；PBKDF2 的盐输入为该 hex 串解码后的 16 字节。
 */
public final class PasswordUtils {

    public static final String ALGORITHM = "PBKDF2WithHmacSHA256";
    private static final String HMAC_ALGORITHM = "HmacSHA256";
    public static final int ITERATIONS = 10000;
    public static final int KEY_LENGTH_BITS = 256;
    public static final int KEY_LENGTH_BYTES = KEY_LENGTH_BITS / 8;
    public static final int SALT_BYTES = 16;

    private static final char[] HEX = "0123456789abcdef".toCharArray();
    private static final SecureRandom RANDOM = new SecureRandom();

    private PasswordUtils() {
    }

    public static String randomSalt() {
        byte[] salt = new byte[SALT_BYTES];
        RANDOM.nextBytes(salt);
        return toHex(salt);
    }

    /**
     * 计算口令摘要：hex(PBKDF2-HMAC-SHA256(password UTF-8, hexToBytes(salt), ITERATIONS, 32 字节))。
     */
    public static String hash(String password, String saltHex) {
        if (password == null) {
            throw new IllegalArgumentException("口令不能为空");
        }
        byte[] salt = fromHex(saltHex);
        byte[] u = prf(password, concat(salt, intToBytes(1)));
        byte[] result = u.clone();
        for (int i = 1; i < ITERATIONS; i++) {
            u = prf(password, u);
            for (int j = 0; j < result.length; j++) {
                result[j] = (byte) (result[j] ^ u[j]);
            }
        }
        return toHex(result);
    }

    public static boolean matches(String rawPassword, String saltHex, String expectedHex) {
        if (rawPassword == null || expectedHex == null) {
            return false;
        }
        String actual = hash(rawPassword, saltHex);
        return constantTimeEquals(actual, expectedHex.toLowerCase());
    }

    private static byte[] prf(String password, byte[] message) {
        try {
            Mac mac = Mac.getInstance(HMAC_ALGORITHM);
            mac.init(new SecretKeySpec(password.getBytes(StandardCharsets.UTF_8), HMAC_ALGORITHM));
            return mac.doFinal(message);
        } catch (Exception e) {
            throw new IllegalStateException("PBKDF2 计算失败", e);
        }
    }

    private static boolean constantTimeEquals(String a, String b) {
        if (a == null || b == null || a.length() != b.length()) {
            return false;
        }
        int diff = 0;
        for (int i = 0; i < a.length(); i++) {
            diff |= a.charAt(i) ^ b.charAt(i);
        }
        return diff == 0;
    }

    private static byte[] concat(byte[] left, byte[] right) {
        byte[] merged = new byte[left.length + right.length];
        System.arraycopy(left, 0, merged, 0, left.length);
        System.arraycopy(right, 0, merged, left.length, right.length);
        return merged;
    }

    private static byte[] intToBytes(int value) {
        return new byte[]{(byte) (value >>> 24), (byte) (value >>> 16), (byte) (value >>> 8), (byte) value};
    }

    public static String toHex(byte[] bytes) {
        if (bytes == null) {
            return null;
        }
        char[] chars = new char[bytes.length * 2];
        for (int i = 0; i < bytes.length; i++) {
            int v = bytes[i] & 0xFF;
            chars[i * 2] = HEX[v >>> 4];
            chars[i * 2 + 1] = HEX[v & 0x0F];
        }
        return new String(chars);
    }

    public static byte[] fromHex(String hex) {
        if (hex == null) {
            throw new IllegalArgumentException("盐不能为空");
        }
        String value = hex.trim();
        if (value.length() != SALT_BYTES * 2) {
            throw new IllegalArgumentException("盐必须是 32 位十六进制字符串");
        }
        byte[] bytes = new byte[SALT_BYTES];
        for (int i = 0; i < SALT_BYTES; i++) {
            int high = Character.digit(value.charAt(i * 2), 16);
            int low = Character.digit(value.charAt(i * 2 + 1), 16);
            if (high < 0 || low < 0) {
                throw new IllegalArgumentException("盐必须是 32 位十六进制字符串");
            }
            bytes[i] = (byte) ((high << 4) | low);
        }
        return bytes;
    }
}
