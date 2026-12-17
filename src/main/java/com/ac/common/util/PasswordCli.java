package com.ac.common.util;

/**
 * 口令摘要生成 CLI（PLAN 2.5）：用于生成 data.sql 中 5 个演示账号的摘要。
 *
 * 用法：
 *   java -cp target/classes com.ac.common.util.PasswordCli Admin@123 a1b2c3d4e5f60718293a4b5c6d7e8f90
 *   java -cp target/classes com.ac.common.util.PasswordCli --gen-salt
 */
public final class PasswordCli {

    private PasswordCli() {
    }

    public static void main(String[] args) {
        if (args.length == 1 && "--gen-salt".equals(args[0])) {
            System.out.println(PasswordUtils.randomSalt());
            return;
        }
        if (args.length < 1 || args.length > 2) {
            System.out.println("usage: PasswordCli <password> [saltHex]");
            System.out.println("       PasswordCli --gen-salt");
            return;
        }
        String password = args[0];
        String salt = args.length == 2 ? args[1] : PasswordUtils.randomSalt();
        String digest = PasswordUtils.hash(password, salt);
        System.out.println("salt=" + salt);
        System.out.println("digest=" + digest);
        System.out.println("iterations=" + PasswordUtils.ITERATIONS);
        System.out.println("keyLengthBits=" + PasswordUtils.KEY_LENGTH_BITS);
    }
}
