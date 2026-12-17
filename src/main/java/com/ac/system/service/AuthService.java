package com.ac.system.service;

import com.ac.system.dto.ChangePasswordReq;
import com.ac.system.dto.LoginReq;
import com.ac.system.dto.LoginResp;
import com.ac.system.dto.UserInfoResp;

/**
 * 登录鉴权服务（PLAN 3.3 第 2、3、4 号）。
 */
public interface AuthService {

    /**
     * 登录：口令错 40101、账号停用/删除 40102，成功返回 token + 用户基本信息。
     */
    LoginResp login(LoginReq req);

    /**
     * 当前登录用户信息（含 roles/perms）。
     */
    UserInfoResp userinfo();

    /**
     * 退出登录：令牌为无状态签名，服务端清理线程上下文即可（前端丢弃 token）。
     */
    void logout();

    /**
     * 修改口令（登录即可）：校验原口令，校验新口令强度（8-32 位且四类字符至少三类），
     * 新口令不能与原口令相同；通过后用新的随机盐重新计算摘要写回 sys_user。
     * 令牌无状态，改密后由客户端自行重新登录，不做服务端黑名单。
     */
    void changePassword(ChangePasswordReq req);
}
