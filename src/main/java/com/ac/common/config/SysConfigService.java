package com.ac.common.config;

/**
 * 系统参数读取（sys_config，键值字符串）。
 * 表不存在 / 键不存在 / 值非法时一律返回调用方给的代码默认值，不抛异常。
 */
public interface SysConfigService {

    String get(String key, String defaultValue);

    int getInt(String key, int defaultValue);

    boolean getBoolean(String key, boolean defaultValue);
}
