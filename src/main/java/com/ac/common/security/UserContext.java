package com.ac.common.security;

/**
 * 当前登录用户上下文（ThreadLocal）。
 * 由 AuthInterceptor.preHandle 写入、afterCompletion 必须清理，避免线程池串号；
 * 审计字段填充（AuditMetaObjectHandler）也从这里取当前用户 id。
 */
public final class UserContext {

    private static final ThreadLocal<CurrentUser> HOLDER = new ThreadLocal<CurrentUser>();

    private UserContext() {
    }

    public static void set(CurrentUser user) {
        HOLDER.set(user);
    }

    public static CurrentUser get() {
        return HOLDER.get();
    }

    public static Long getUserId() {
        CurrentUser user = HOLDER.get();
        return user == null ? null : user.getId();
    }

    public static String getUsername() {
        CurrentUser user = HOLDER.get();
        return user == null ? null : user.getUsername();
    }

    public static void setUserId(Long userId) {
        CurrentUser user = HOLDER.get();
        if (user == null) {
            user = new CurrentUser();
            HOLDER.set(user);
        }
        user.setId(userId);
    }

    public static void clear() {
        HOLDER.remove();
    }
}
