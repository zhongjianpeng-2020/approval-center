package com.ac.open.callback;

import com.ac.common.util.JsonUtils;
import com.ac.flow.instance.entity.FlowInstance;
import com.ac.flow.instance.mapper.FlowInstanceMapper;
import com.ac.open.entity.OpenApp;
import com.ac.open.entity.OpenCallbackLog;
import com.ac.open.entity.OpenInstance;
import com.ac.open.mapper.OpenAppMapper;
import com.ac.open.mapper.OpenCallbackLogMapper;
import com.ac.open.mapper.OpenInstanceMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 实例结束回调：写入 open_callback_log 并在事务提交后异步推送。
 * 1) 只有由开放应用创建（open_instance 有映射）且配置了 callback_url、status=1 的应用才发回调；
 * 2) 同一实例同一事件只写一条日志（重放走接口，不重复生成）；
 * 3) 任何异常都在这里吞掉并记日志，调用方（引擎 / 任务服务）完全无感。
 */
@Component
public class OpenCallbackNotifierImpl implements OpenCallbackNotifier {

    private static final Logger log = LoggerFactory.getLogger(OpenCallbackNotifierImpl.class);

    public static final String EVENT_INSTANCE_FINISHED = "INSTANCE_FINISHED";

    private static final DateTimeFormatter FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final FlowInstanceMapper flowInstanceMapper;
    private final OpenInstanceMapper openInstanceMapper;
    private final OpenAppMapper openAppMapper;
    private final OpenCallbackLogMapper openCallbackLogMapper;
    private final OpenCallbackDispatcher dispatcher;

    public OpenCallbackNotifierImpl(FlowInstanceMapper flowInstanceMapper, OpenInstanceMapper openInstanceMapper,
                                    OpenAppMapper openAppMapper, OpenCallbackLogMapper openCallbackLogMapper,
                                    OpenCallbackDispatcher dispatcher) {
        this.flowInstanceMapper = flowInstanceMapper;
        this.openInstanceMapper = openInstanceMapper;
        this.openAppMapper = openAppMapper;
        this.openCallbackLogMapper = openCallbackLogMapper;
        this.dispatcher = dispatcher;
    }

    @Override
    public void instanceFinished(Long instanceId) {
        try {
            doNotify(instanceId);
        } catch (Throwable e) {
            // 回调绝不能影响主流程：异常只落日志
            log.error("[open-callback] 生成回调日志失败 instanceId={}（主流程不受影响）", instanceId, e);
        }
    }

    private void doNotify(Long instanceId) {
        if (instanceId == null) {
            return;
        }
        FlowInstance instance = flowInstanceMapper.selectById(instanceId);
        if (instance == null || instance.getStatus() == null) {
            return;
        }
        int status = instance.getStatus().intValue();
        if (status != 2 && status != 3 && status != 5) {
            return;
        }
        OpenInstance relation = openInstanceMapper.selectByInstanceId(instanceId);
        if (relation == null) {
            // 站内发起（非开放接口创建）的实例没有归属应用，不发回调
            return;
        }
        OpenApp app = openAppMapper.selectByAppKey(relation.getAppKey());
        if (app == null || app.getCallbackUrl() == null || app.getCallbackUrl().trim().isEmpty()) {
            return;
        }
        if (app.getStatus() == null || app.getStatus().intValue() != 1) {
            log.info("[open-callback] 应用已停用，跳过回调 appKey={} instanceNo={}", app.getAppKey(),
                    instance.getInstanceNo());
            return;
        }
        if (openCallbackLogMapper.countByEvent(app.getAppKey(), EVENT_INSTANCE_FINISHED,
                instance.getInstanceNo()) > 0) {
            log.debug("[open-callback] 已存在回调日志，跳过重复触发 instanceNo={}", instance.getInstanceNo());
            return;
        }
        Map<String, Object> payload = new LinkedHashMap<String, Object>();
        payload.put("eventType", EVENT_INSTANCE_FINISHED);
        payload.put("instanceNo", instance.getInstanceNo());
        payload.put("flowCode", instance.getFlowCode());
        payload.put("status", instance.getStatus());
        payload.put("title", instance.getTitle());
        payload.put("initiatorName", instance.getInitiatorName());
        payload.put("endTime", instance.getEndTime() == null ? null : FMT.format(instance.getEndTime()));
        payload.put("timestamp", System.currentTimeMillis());
        String payloadJson = JsonUtils.toJson(payload);

        LocalDateTime now = LocalDateTime.now();
        OpenCallbackLog row = new OpenCallbackLog();
        row.setAppKey(app.getAppKey());
        row.setEventType(EVENT_INSTANCE_FINISHED);
        row.setInstanceNo(instance.getInstanceNo());
        row.setPayload(payloadJson);
        row.setRetryCount(Integer.valueOf(0));
        row.setStatus(Integer.valueOf(0));
        // 首次推送立即异步执行；next_retry_time 是「首次失败后第一次重试」的时间
        row.setNextRetryTime(now.plusMinutes(1));
        openCallbackLogMapper.insert(row);
        log.info("[open-callback] 写入回调日志 logId={} appKey={} instanceNo={} status={}", row.getId(),
                app.getAppKey(), instance.getInstanceNo(), instance.getStatus());
        scheduleDispatch(row.getId());
    }

    /**
     * 事务内只落库，推送必须等提交后：回滚时日志行一起消失，不会出现「实例没结束却已回调」。
     */
    private void scheduleDispatch(final Long logId) {
        final Runnable task = new Runnable() {
            @Override
            public void run() {
                dispatcher.dispatchAsync(logId, false);
            }
        };
        try {
            if (TransactionSynchronizationManager.isSynchronizationActive()) {
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override
                    public void afterCommit() {
                        task.run();
                    }
                });
                return;
            }
        } catch (IllegalStateException e) {
            log.debug("[open-callback] 当前无事务同步，直接异步推送 logId={}", logId);
        }
        task.run();
    }
}
