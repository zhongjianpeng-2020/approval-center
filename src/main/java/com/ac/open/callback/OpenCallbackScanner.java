package com.ac.open.callback;

import com.ac.open.entity.OpenCallbackLog;
import com.ac.open.mapper.OpenCallbackLogMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 回调重试扫描：每 30 秒扫一次 next_retry_time 已到的待发日志并异步重推。
 * 间隔与首次延迟可用 app.open.callback.scan-interval-ms / initial-delay-ms 覆盖；
 * 测试上下文可用 app.open.callback.sched.enabled=false 关闭定时触发（手工 replay 仍然可用）。
 */
@Component
@ConditionalOnProperty(name = "app.open.callback.sched.enabled", havingValue = "true", matchIfMissing = true)
public class OpenCallbackScanner {

    private static final Logger log = LoggerFactory.getLogger(OpenCallbackScanner.class);

    private static final int BATCH_SIZE = 50;

    private final OpenCallbackLogMapper openCallbackLogMapper;
    private final OpenCallbackDispatcher dispatcher;

    public OpenCallbackScanner(OpenCallbackLogMapper openCallbackLogMapper, OpenCallbackDispatcher dispatcher) {
        this.openCallbackLogMapper = openCallbackLogMapper;
        this.dispatcher = dispatcher;
    }

    @Scheduled(initialDelayString = "${app.open.callback.initial-delay-ms:10000}",
            fixedDelayString = "${app.open.callback.scan-interval-ms:30000}")
    public void scanOnSchedule() {
        scanOnce();
    }

    /**
     * 执行一次扫描（也便于测试/排障手工触发）。
     */
    public int scanOnce() {
        int dispatched = 0;
        try {
            List<OpenCallbackLog> due = openCallbackLogMapper.selectDue(LocalDateTime.now(), BATCH_SIZE);
            for (OpenCallbackLog row : due) {
                dispatcher.dispatchAsync(row.getId(), true);
                dispatched++;
            }
            if (dispatched > 0) {
                log.info("[open-callback] 扫描到 {} 条待重试回调并已提交异步推送", dispatched);
            }
        } catch (Exception e) {
            log.error("[open-callback] 回调重试扫描失败", e);
        }
        return dispatched;
    }
}
