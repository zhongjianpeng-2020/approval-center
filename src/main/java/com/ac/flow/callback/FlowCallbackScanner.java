package com.ac.flow.callback;

import com.ac.flow.callback.entity.FlowCallbackLog;
import com.ac.flow.callback.mapper.FlowCallbackLogMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 回调节点重试扫描：每 30 秒扫描 next_retry_time<=now 且 status=0（待发兜底）或 status=2 且 retry_count<3
 * （等待退避重试）的记录并异步重发。间隔可用 app.flow.callback.scan-interval-ms 覆盖；
 * 测试可用 app.flow.callback.sched.enabled=false 关闭定时触发（手工 replay 仍然可用）。
 */
@Component
@ConditionalOnProperty(name = "app.flow.callback.sched.enabled", havingValue = "true", matchIfMissing = true)
public class FlowCallbackScanner {

    private static final Logger log = LoggerFactory.getLogger(FlowCallbackScanner.class);
    private static final int BATCH_SIZE = 50;

    private final FlowCallbackLogMapper flowCallbackLogMapper;
    private final FlowCallbackDispatcher dispatcher;

    public FlowCallbackScanner(FlowCallbackLogMapper flowCallbackLogMapper, FlowCallbackDispatcher dispatcher) {
        this.flowCallbackLogMapper = flowCallbackLogMapper;
        this.dispatcher = dispatcher;
    }

    @Scheduled(initialDelayString = "${app.flow.callback.initial-delay-ms:10000}",
            fixedDelayString = "${app.flow.callback.scan-interval-ms:30000}")
    public void scanOnSchedule() {
        scanOnce();
    }

    /** 执行一次扫描（也便于测试/排障手工触发）。 */
    public int scanOnce() {
        int dispatched = 0;
        try {
            List<FlowCallbackLog> due = flowCallbackLogMapper.selectDue(LocalDateTime.now(), BATCH_SIZE);
            for (FlowCallbackLog row : due) {
                dispatcher.dispatchAsync(row.getId());
                dispatched++;
            }
            if (dispatched > 0) {
                log.info("[flow-callback] 扫描到 {} 条待发送/待重试回调并已提交异步发送", dispatched);
            }
        } catch (Exception e) {
            log.error("[flow-callback] 回调重试扫描失败", e);
        }
        return dispatched;
    }
}
