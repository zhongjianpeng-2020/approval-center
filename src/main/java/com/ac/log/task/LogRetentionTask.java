package com.ac.log.task;

import com.ac.log.service.LogService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 日志保留期清理（FR-SYS-05）：每天凌晨 03:20 物理删除 180 天前的登录日志与操作日志。
 * 可用 app.log.retention.enabled=false 关闭；cron 可用 app.log.retention.cron 覆盖。
 * 不引入调度框架，复用启动类上的 @EnableScheduling（与 TimeoutScanner 同一机制）。
 */
@Component
@ConditionalOnProperty(name = "app.log.retention.enabled", havingValue = "true", matchIfMissing = true)
public class LogRetentionTask {

    private static final Logger log = LoggerFactory.getLogger(LogRetentionTask.class);

    /** 登录 / 操作日志保留天数（物理删除更早的数据）。 */
    public static final int RETENTION_DAYS = 180;

    private final LogService logService;

    public LogRetentionTask(LogService logService) {
        this.logService = logService;
    }

    @Scheduled(cron = "${app.log.retention.cron:0 20 3 * * ?}")
    public void cleanExpiredLogs() {
        try {
            int rows = logService.cleanExpired(RETENTION_DAYS);
            log.debug("[log] 定时清理过期日志完成 retentionDays={} deletedRows={}", RETENTION_DAYS, rows);
        } catch (Throwable t) {
            log.warn("[log] 定时清理过期日志失败：{}", t.getMessage());
        }
    }
}
