package com.ac.common.web;

import java.util.UUID;

/**
 * traceId 线程上下文：由 TraceIdFilter 写入，Result 读取后回填到 body。
 */
public final class TraceIdContext {

    public static final String HEADER = "X-Trace-Id";
    public static final int MAX_LENGTH = 64;

    private static final ThreadLocal<String> HOLDER = new ThreadLocal<String>();

    private TraceIdContext() {
    }

    public static void set(String traceId) {
        HOLDER.set(traceId);
    }

    public static String get() {
        return HOLDER.get();
    }

    public static String getOrCreate() {
        String traceId = HOLDER.get();
        if (traceId == null || traceId.trim().isEmpty()) {
            traceId = newTraceId();
            HOLDER.set(traceId);
        }
        return traceId;
    }

    public static String newTraceId() {
        return UUID.randomUUID().toString().replace("-", "");
    }

    public static void clear() {
        HOLDER.remove();
    }
}
