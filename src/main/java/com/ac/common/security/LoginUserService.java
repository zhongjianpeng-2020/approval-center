package com.ac.common.security;

/**
 * 登录用户加载扩展点：由 system 包实现（common 定义接口、system 提供实现，避免 common 反向依赖业务包）。
 * 每次请求都重新加载，保证停用/删除后旧令牌立即失效（40102）。
 */
public interface LoginUserService {

    /**
     * 按用户 id 加载当前用户（含角色与权限标识）；用户不存在、已删除或已停用时返回 null。
     */
    CurrentUser loadByUserId(Long userId);

    /**
     * 按登录账号加载当前用户（含角色与权限标识）；用户不存在、已删除或已停用时返回 null。
     */
    CurrentUser loadByUsername(String username);
}
