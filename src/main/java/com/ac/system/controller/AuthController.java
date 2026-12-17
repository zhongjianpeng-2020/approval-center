package com.ac.system.controller;

import com.ac.common.web.Result;
import com.ac.system.dto.ChangePasswordReq;
import com.ac.system.dto.LoginReq;
import com.ac.system.dto.LoginResp;
import com.ac.system.dto.UserInfoResp;
import com.ac.system.service.AuthService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 鉴权接口（PLAN 3.3 第 2、3、4 号）。
 * /auth/login 在 WebMvcConfig 中放行；/auth/userinfo 与 /auth/logout 仅需登录。
 */
@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {

    private final AuthService authService;

    public AuthController(AuthService authService) {
        this.authService = authService;
    }

    @PostMapping("/login")
    public Result<LoginResp> login(@RequestBody LoginReq req) {
        return Result.ok(authService.login(req));
    }

    @GetMapping("/userinfo")
    public Result<UserInfoResp> userinfo() {
        return Result.ok(authService.userinfo());
    }

    @PostMapping("/logout")
    public Result<Void> logout() {
        authService.logout();
        return Result.ok();
    }

    /**
     * 修改口令（登录即可）：body {oldPassword, newPassword}；失败统一 40001（原密码不正确 /
     * 强度不足 / 新旧相同），成功 data:null。令牌无状态，客户端改密后自行重新登录。
     */
    @PostMapping("/change-password")
    public Result<Void> changePassword(@RequestBody ChangePasswordReq req) {
        authService.changePassword(req);
        return Result.ok();
    }
}
