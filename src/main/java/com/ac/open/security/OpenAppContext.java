package com.ac.open.security;

import com.ac.open.entity.OpenApp;

import javax.servlet.http.HttpServletRequest;

/**
 * 当前请求的开放应用上下文（ThreadLocal），由 OpenAuthInterceptor 写入、afterCompletion 清理。
 * 与登录态的 UserContext 相互独立：/open/** 的发起人身份由配置绑定，不来自这里。
 */
public final class OpenAppContext {

    private static final ThreadLocal<OpenApp> HOLDER = new ThreadLocal<OpenApp>();

    private OpenAppContext() {
    }

    public static void set(OpenApp app) {
        HOLDER.set(app);
    }

    public static OpenApp get() {
        return HOLDER.get();
    }

    public static void clear() {
        HOLDER.remove();
    }
}
