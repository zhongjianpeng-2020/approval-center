package com.ac.system.dto;

import lombok.Data;

import java.io.Serializable;

/** 修改口令请求体（POST /api/v1/auth/change-password）：{oldPassword, newPassword}。 */
@Data
public class ChangePasswordReq implements Serializable {

    private static final long serialVersionUID = 1L;

    private String oldPassword;

    private String newPassword;
}
