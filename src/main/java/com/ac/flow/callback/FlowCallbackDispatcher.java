package com.ac.flow.callback;

import com.ac.flow.callback.entity.FlowCallbackLog;
import com.ac.flow.callback.mapper.FlowCallbackLogMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.concurrent.RejectedExecutionException;

/**
 * 回调节点发送器（异步 + 失败退避）：
 * - 首次发送：写日志后事务提交即异步执行（status=0）；
 * - 失败（超时/非 2xx/连接异常）→ status=2，按 1 分钟、5 分钟、30 分钟三次重试；
 *   重试次数用尽后保持 status=2 死信（next_retry_time 置 null，扫描器不再捞起）；
 * - 扫描器每 30 秒扫 next_retry_time<=now 且 status=0（待发兜底）或 status=2 且 retry_count<3 的记录；
 * - 发送前用 claim 原子占位（租约 120 秒），保证首次异步与扫描器不会并发重复发送；
 * - 任何异常都在本类吞掉并记日志，绝不回传到审批主流程。
 */
@Component
public class FlowCallbackDispatcher {

    private static final Logger log = LoggerFactory.getLogger(FlowCallbackDispatcher.class);

    public static final int MAX_RETRY = 3;
    /** 退避分钟数：首次失败后第 1 次重试 +1 分钟；第 2 次 +5 分钟；第 3 次 +30 分钟。 */
    public static final int[] RETRY_DELAY_MINUTES = new int[]{1, 5, 30};
    /** 占位租约：最长请求 30 秒，租约 120 秒足以覆盖一次在途发送；进程崩溃后租约到期会被重扫。 */
    private static final int CLAIM_LEASE_SECONDS = 120;

    private final FlowCallbackLogMapper flowCallbackLogMapper;
    private final FlowCallbackSender sender;
    private final ThreadPoolTaskExecutor executor;

    public FlowCallbackDispatcher(FlowCallbackLogMapper flowCallbackLogMapper, FlowCallbackSender sender,
                                  @Qualifier("flowCallbackExecutor") ThreadPoolTaskExecutor executor) {
        this.flowCallbackLogMapper = flowCallbackLogMapper;
        this.sender = sender;
        this.executor = executor;
    }

    /** 异步发送一条日志（首次发送与扫描重试共用；是否属于重试由记录当时的 status 决定）。 */
    public void dispatchAsync(final Long logId) {
        if (logId == null) {
            return;
        }
        try {
            executor.execute(new Runnable() {
                @Override
                public void run() {
                    try {
                        doSend(logId);
                    } catch (Throwable e) {
                        log.error("[flow-callback] 回调发送异常 id={}（已隔离，不影响主流程）", logId, e);
                    }
                }
            });
        } catch (RejectedExecutionException e) {
            log.error("[flow-callback] 回调线程池已满，id={} 留待扫描器重试", logId);
        } catch (Throwable e) {
            log.error("[flow-callback] 提交回调任务失败 id={}（已隔离，留待扫描器重试）", logId, e);
        }
    }

    private void doSend(Long logId) {
        FlowCallbackLog record = flowCallbackLogMapper.selectById(logId);
        if (record == null) {
            return;
        }
        LocalDateTime now = LocalDateTime.now();
        int claimed = flowCallbackLogMapper.claim(logId, now, now.plusSeconds(CLAIM_LEASE_SECONDS));
        if (claimed == 0) {
            log.debug("[flow-callback] 记录已由其它线程处理或尚未到期，跳过 id={}", logId);
            return;
        }
        int retryCount = record.getRetryCount() == null ? 0 : record.getRetryCount().intValue();
        // status=2 表示此前至少失败过一次，本次属于退避重试；status=0 是首次发送（或首次异步丢失后的兜底）
        boolean retryAttempt = record.getStatus() != null && record.getStatus().intValue() == 2;
        FlowCallbackSender.SendResult result = sender.send(record.getUrl(), record.getMethod(),
                record.getCallbackHeaders(), record.getRequestBody(), record.getTimeoutSeconds());
        int newRetryCount = retryCount + (retryAttempt ? 1 : 0);
        if (result.isSuccess()) {
            // retry_count 记录实际执行过的重试次数：首次成功 0，第 N 次重试成功 N
            flowCallbackLogMapper.markSuccess(logId, newRetryCount, result.getResponseCode(),
                    result.getResponseBody());
            log.info("[flow-callback] 回调成功 id={} instanceNo={} node={} url={} http={} retry={}", logId,
                    record.getInstanceNo(), record.getNodeCode(), record.getUrl(), result.getResponseCode(),
                    newRetryCount);
            return;
        }
        if (newRetryCount >= MAX_RETRY) {
            flowCallbackLogMapper.markFailure(logId, newRetryCount, null, result.getResponseCode(),
                    result.getResponseBody(), result.getError());
            log.error("[flow-callback] 重试 3 次仍失败，置死信 id={} instanceNo={} node={} url={} http={} err={}",
                    logId, record.getInstanceNo(), record.getNodeCode(), record.getUrl(),
                    result.getResponseCode(), result.getError());
            return;
        }
        LocalDateTime nextRetryTime = LocalDateTime.now().plusMinutes(RETRY_DELAY_MINUTES[newRetryCount]);
        flowCallbackLogMapper.markFailure(logId, newRetryCount, nextRetryTime, result.getResponseCode(),
                result.getResponseBody(), result.getError());
        log.warn("[flow-callback] 回调失败 id={} instanceNo={} url={} http={} err={}，{} 分钟后重试（第 {} 次）",
                logId, record.getInstanceNo(), record.getUrl(), result.getResponseCode(), result.getError(),
                RETRY_DELAY_MINUTES[newRetryCount], newRetryCount + 1);
    }
}
