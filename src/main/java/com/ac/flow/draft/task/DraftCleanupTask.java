package com.ac.flow.draft.task;

import com.ac.flow.draft.service.DraftService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 草稿保留期清理（P1 FR-APV-03）：每天凌晨 03:30 逻辑删除 updated_time 超过 30 天的草稿并打日志。
 * 可用 app.draft.cleanup.enabled=false 关闭；cron 可用 app.draft.cleanup.cron 覆盖。
 * 复用启动类上的 @EnableScheduling（与 TimeoutScanner / LogRetentionTask 同一机制）。
 */
@Component
@ConditionalOnProperty(name = "app.draft.cleanup.enabled", havingValue = "true", matchIfMissing = true)
public class DraftCleanupTask {

    private static final Logger log = LoggerFactory.getLogger(DraftCleanupTask.class);

    /** 草稿保留天数（超过 30 天未更新的草稿自动清理）。 */
    public static final int RETENTION_DAYS = 30;

    private final DraftService draftService;

    public DraftCleanupTask(DraftService draftService) {
        this.draftService = draftService;
    }

    @Scheduled(cron = "${app.draft.cleanup.cron:0 30 3 * * ?}")
    public void cleanExpiredDrafts() {
        try {
            int rows = draftService.cleanExpired(RETENTION_DAYS);
            log.info("[draft] 定时清理超期草稿完成 retentionDays={} deletedRows={}", RETENTION_DAYS, rows);
        } catch (Throwable t) {
            log.warn("[draft] 定时清理超期草稿失败：{}", t.getMessage());
        }
    }
}
