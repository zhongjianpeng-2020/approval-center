package com.ac.system.dto;

import java.io.Serializable;

/**
 * 登录请求（PLAN 3.3 第 2 号）：username + password。
 */
public class LoginReq implements Serializable {

    private static final long serialVersionUID = 1L;

    private String username;
    private String password;

    public String getUsername() {
        return username;
    }

    public void setUsername(String username) {
        this.username = username;
    }

    public String getPassword() {
        return password;
    }

    public void setPassword(String password) {
        this.password = password;
    }
}
