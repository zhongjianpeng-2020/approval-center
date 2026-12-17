package com.ac.open.security;

import org.springframework.stereotype.Component;

import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * nonce 防重放（内存实现，单实例部署足够；多实例部署应换 Redis 等共享存储）：
 * 1) key = appKey + ":" + nonce，value = 过期时间戳；
 * 2) 5 分钟窗口内同一 nonce 第二次出现返回 false（调用方回 401）；
 * 3) 每 30 秒惰性清理一次过期条目，避免内存无界增长（不引入 Caffeine 等外部依赖）。
 */
@Component
public class OpenNonceStore {

    private static final long TTL_MS = 5L * 60L * 1000L;
    private static final long CLEAN_INTERVAL_MS = 30L * 1000L;

    private final ConcurrentHashMap<String, Long> nonces = new ConcurrentHashMap<String, Long>();
    private final AtomicLong lastCleanup = new AtomicLong(0L);

    /**
     * 登记 nonce：首次出现返回 true；5 分钟内重复返回 false。
     */
    public boolean markIfAbsent(String appKey, String nonce) {
        long now = System.currentTimeMillis();
        cleanupIfNeeded(now);
        String key = appKey + ':' + nonce;
        Long expireAt = nonces.get(key);
        if (expireAt != null && expireAt.longValue() > now) {
            return false;
        }
        Long previous = nonces.put(key, Long.valueOf(now + TTL_MS));
        return previous == null || previous.longValue() <= now;
    }

    private void cleanupIfNeeded(long now) {
        long last = lastCleanup.get();
        if (now - last < CLEAN_INTERVAL_MS) {
            return;
        }
        if (!lastCleanup.compareAndSet(last, now)) {
            return;
        }
        for (Iterator<Map.Entry<String, Long>> iterator = nonces.entrySet().iterator(); iterator.hasNext();) {
            Map.Entry<String, Long> entry = iterator.next();
            if (entry.getValue() != null && entry.getValue().longValue() <= now) {
                iterator.remove();
            }
        }
    }
}
