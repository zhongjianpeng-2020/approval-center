package com.ac.system.dto;

import java.io.Serializable;

/**
 * 重置口令请求（PLAN 3.3 第 10 号）：newPassword。
 */
public class ResetPasswordReq implements Serializable {

    private static final long serialVersionUID = 1L;

    private String newPassword;

    public String getNewPassword() {
        return newPassword;
    }

    public void setNewPassword(String newPassword) {
        this.newPassword = newPassword;
    }
}
