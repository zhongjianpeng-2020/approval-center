package com.ac.flow.timeout.service.impl;

import com.ac.common.config.SysConfigService;
import com.ac.common.directory.UserDirectory;
import com.ac.common.directory.UserRef;
import com.ac.flow.instance.entity.FlowInstance;
import com.ac.flow.instance.mapper.FlowInstanceMapper;
import com.ac.flow.task.entity.FlowTask;
import com.ac.flow.task.mapper.FlowRecordMapper;
import com.ac.flow.task.mapper.FlowTaskMapper;
import com.ac.flow.task.service.RecordService;
import com.ac.flow.task.service.TaskService;
import com.ac.message.service.MessageService;
import com.ac.flow.timeout.dto.TimeoutScanResultVO;
import com.ac.flow.timeout.service.TimeoutService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 超时提醒与自动动作实现（需求 4.6.5）。
 *
 * <p>扫描口径：flow_task.task_status=0 且 due_time &lt; 当前时间；按 id 游标分批，每批最多 200 条，
 * 单轮最多 {@code MAX_BATCHES} 批，避免一次定时任务吃满数据库。</p>
 *
 * <p>动作：</p>
 * 1) 提醒（task.timeout.remind.enabled=true，默认）：写了一条 action=REMIND / opinion=超时提醒 的
 *    flow_record，并打日志；同一任务只提醒一次（按 task_id + action 去重），避免每 5 分钟刷屏。
 * 2) 自动动作（task.timeout.action）：仅当「已超时小时数 &gt;= task.timeout.auto.hours（默认 72）」才执行；
 *    AUTO_APPROVE 走与人工同意一致的引擎推进（意见=系统超时自动通过）；
 *    TRANSFER_LEADER 转办给发起人直属上级（复用 transfer 逻辑）；NONE 只提醒。
 * 3) 并发安全：所有推进都走 flow_task 的条件更新（WHERE task_status = 0），
 *    影响 0 行说明任务已被用户处理，直接跳过，不会重复推进。
 */
@Service
public class TimeoutServiceImpl implements TimeoutService {

    private static final Logger log = LoggerFactory.getLogger(TimeoutServiceImpl.class);
    private static final int BATCH_SIZE = 200;
    private static final int MAX_BATCHES = 50;
    private static final int DEFAULT_AUTO_HOURS = 72;
    private static final String DEFAULT_ACTION = "NONE";
    private static final String ACTION_NONE = "NONE";
    private static final String ACTION_AUTO_APPROVE = "AUTO_APPROVE";
    private static final String ACTION_TRANSFER_LEADER = "TRANSFER_LEADER";
    private static final String ACTION_REMIND = "REMIND";
    private static final String OPINION_REMIND = "超时提醒";
    private static final String OPINION_AUTO_APPROVE = "系统超时自动通过";
    private static final String OPINION_TRANSFER = "系统超时自动转办";
    private static final String SYSTEM_OPERATOR_NAME = "系统超时自动";
    private static final int INSTANCE_RUNNING = 1;

    private final SysConfigService sysConfigService;
    private final FlowTaskMapper flowTaskMapper;
    private final FlowRecordMapper flowRecordMapper;
    private final FlowInstanceMapper flowInstanceMapper;
    private final RecordService recordService;
    private final TaskService taskService;
    private final UserDirectory userDirectory;
    private final MessageService messageService;

    public TimeoutServiceImpl(SysConfigService sysConfigService, FlowTaskMapper flowTaskMapper,
                              FlowRecordMapper flowRecordMapper, FlowInstanceMapper flowInstanceMapper,
                              RecordService recordService, TaskService taskService,
                              UserDirectory userDirectory, MessageService messageService) {
        this.sysConfigService = sysConfigService;
        this.flowTaskMapper = flowTaskMapper;
        this.flowRecordMapper = flowRecordMapper;
        this.flowInstanceMapper = flowInstanceMapper;
        this.recordService = recordService;
        this.taskService = taskService;
        this.userDirectory = userDirectory;
        this.messageService = messageService;
    }

    @Override
    public TimeoutScanResultVO scan() {
        boolean remindEnabled = sysConfigService.getBoolean("task.timeout.remind.enabled", true);
        String action = normalizeAction(sysConfigService.get("task.timeout.action", DEFAULT_ACTION));
        int autoHours = sysConfigService.getInt("task.timeout.auto.hours", DEFAULT_AUTO_HOURS);
        if (autoHours < 0) {
            autoHours = DEFAULT_AUTO_HOURS;
        }
        TimeoutScanResultVO result = new TimeoutScanResultVO();
        result.setAction(action);
        LocalDateTime now = LocalDateTime.now();
        long lastId = 0L;
        int batches = 0;
        for (int batch = 0; batch < MAX_BATCHES; batch++) {
            List<FlowTask> tasks = flowTaskMapper.selectTimeoutBatch(now, lastId, BATCH_SIZE);
            if (tasks.isEmpty()) {
                break;
            }
            batches++;
            for (FlowTask task : tasks) {
                if (task.getId() != null && task.getId().longValue() > lastId) {
                    lastId = task.getId().longValue();
                }
                result.setScanned(result.getScanned() + 1);
                try {
                    handleOne(task, remindEnabled, action, autoHours, now, result);
                } catch (Exception e) {
                    result.setSkipped(result.getSkipped() + 1);
                    log.warn("[timeout] 处理超时任务失败 taskId={}：{}", task.getId(), e.getMessage());
                }
            }
            if (tasks.size() < BATCH_SIZE) {
                break;
            }
        }
        log.info("[timeout] 扫描结束 batches={} scanned={} reminded={} autoApproved={} transferred={} skipped={} action={}",
                batches, result.getScanned(), result.getReminded(), result.getAutoApproved(),
                result.getTransferred(), result.getSkipped(), action);
        return result;
    }

    private void handleOne(FlowTask task, boolean remindEnabled, String action, int autoHours,
                           LocalDateTime now, TimeoutScanResultVO result) {
        // 标记 timeout_flag（条件更新，任务已被处理则影响 0 行，忽略即可）
        flowTaskMapper.markTimeoutFlag(task.getId());
        if (remindEnabled && flowRecordMapper.countByTaskAndAction(task.getId(), ACTION_REMIND) == 0) {
            recordService.write(task.getInstanceId(), task.getId(), task.getNodeCode(), task.getNodeName(),
                    ACTION_REMIND, task.getAssigneeId(), task.getAssigneeName(), OPINION_REMIND, null);
            result.setReminded(result.getReminded() + 1);
            // 站内信：超时提醒给当前处理人（best-effort；同一任务只写一次 REMIND，故只发一次）
            FlowInstance remindInstance = flowInstanceMapper.selectById(task.getInstanceId());
            if (remindInstance != null) {
                messageService.sendUrge(remindInstance, task.getNodeName(), task.getAssigneeId());
            }
            log.info("[timeout] 超时提醒 taskId={} instance={} node={} assignee={}({}) dueTime={}",
                    task.getId(), task.getInstanceNo(), task.getNodeCode(), task.getAssigneeId(),
                    task.getAssigneeName(), task.getDueTime());
        }
        if (ACTION_NONE.equals(action) || task.getDueTime() == null) {
            return;
        }
        // 自动动作阈值：due_time + autoHours <= now 才执行
        if (task.getDueTime().plusHours(autoHours).isAfter(now)) {
            return;
        }
        FlowInstance instance = flowInstanceMapper.selectById(task.getInstanceId());
        if (instance == null || instance.getStatus() == null
                || instance.getStatus().intValue() != INSTANCE_RUNNING) {
            result.setSkipped(result.getSkipped() + 1);
            log.info("[timeout] 实例不在审批中，跳过自动动作 taskId={} instance={}", task.getId(), task.getInstanceId());
            return;
        }
        if (ACTION_AUTO_APPROVE.equals(action)) {
            taskService.approveBySystem(task.getId(), OPINION_AUTO_APPROVE);
            result.setAutoApproved(result.getAutoApproved() + 1);
            log.info("[timeout] 自动通过 taskId={} instance={} node={} 意见={}",
                    task.getId(), instance.getInstanceNo(), task.getNodeCode(), OPINION_AUTO_APPROVE);
            return;
        }
        if (ACTION_TRANSFER_LEADER.equals(action)) {
            UserRef leader = userDirectory.findLeaderLevel(instance.getInitiatorId(), 1);
            if (leader == null) {
                result.setSkipped(result.getSkipped() + 1);
                log.warn("[timeout] 找不到发起人直属上级，跳过转办 taskId={} initiator={}",
                        task.getId(), instance.getInitiatorId());
                return;
            }
            if (leader.getId().equals(task.getAssigneeId())) {
                result.setSkipped(result.getSkipped() + 1);
                log.warn("[timeout] 直属上级就是当前处理人，跳过转办 taskId={} leader={}",
                        task.getId(), leader.getId());
                return;
            }
            taskService.transferBySystem(task.getId(), leader.getId(), OPINION_TRANSFER);
            result.setTransferred(result.getTransferred() + 1);
            log.info("[timeout] 自动转办 taskId={} instance={} -> leader={}({})",
                    task.getId(), instance.getInstanceNo(), leader.getId(), leader.getRealName());
        }
    }

    /** 动作归一：空/未知一律按 NONE（只提醒），绝不因为配置写错而误推进流程。 */
    private String normalizeAction(String value) {
        if (value == null || value.trim().isEmpty()) {
            return ACTION_NONE;
        }
        String action = value.trim().toUpperCase();
        if (ACTION_AUTO_APPROVE.equals(action) || ACTION_TRANSFER_LEADER.equals(action)) {
            return action;
        }
        if (!ACTION_NONE.equals(action)) {
            log.warn("[timeout] 未知的 task.timeout.action={}，按 NONE 处理", value);
        }
        return ACTION_NONE;
    }
}
