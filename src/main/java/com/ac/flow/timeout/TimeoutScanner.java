package com.ac.flow.timeout;

import com.ac.flow.timeout.dto.TimeoutScanResultVO;
import com.ac.flow.timeout.service.TimeoutService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 超时定时扫描（Spring 自带 @Scheduled，不引入调度框架）。
 * 默认每 5 分钟一次（first 60s 后开始），扫描间隔与首次延迟可用配置覆盖：
 * app.task.timeout.scan-interval-ms / app.task.timeout.initial-delay-ms。
 * 测试上下文可用 app.task.timeout.sched.enabled=false 关闭定时触发（手工接口仍然可用）。
 */
@Component
@ConditionalOnProperty(name = "app.task.timeout.sched.enabled", havingValue = "true", matchIfMissing = true)
public class TimeoutScanner {

    private static final Logger log = LoggerFactory.getLogger(TimeoutScanner.class);

    private final TimeoutService timeoutService;

    public TimeoutScanner(TimeoutService timeoutService) {
        this.timeoutService = timeoutService;
    }

    @Scheduled(initialDelayString = "${app.task.timeout.initial-delay-ms:60000}",
            fixedDelayString = "${app.task.timeout.scan-interval-ms:300000}")
    public void scanOnSchedule() {
        try {
            TimeoutScanResultVO result = timeoutService.scan();
            log.info("[timeout] 定时扫描完成 scanned={} reminded={} autoApproved={} transferred={} skipped={} action={}",
                    result.getScanned(), result.getReminded(), result.getAutoApproved(),
                    result.getTransferred(), result.getSkipped(), result.getAction());
        } catch (Exception e) {
            log.error("[timeout] 定时扫描失败", e);
        }
    }
}
