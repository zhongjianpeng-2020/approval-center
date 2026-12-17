package com.ac.flow.task.service.impl;

import com.ac.common.directory.UserDirectory;
import com.ac.common.directory.UserRef;
import com.ac.common.security.CurrentUser;
import com.ac.common.security.UserContext;
import com.ac.common.util.PageUtils;
import com.ac.common.web.BizException;
import com.ac.common.web.PageResult;
import com.ac.common.web.ResultCode;
import com.ac.flow.delegate.service.DelegateService;
import com.ac.flow.delegate.DelegateTarget;
import com.ac.flow.engine.ApproverResolver;
import com.ac.flow.engine.FlowDsl;
import com.ac.flow.engine.FlowEngine;
import com.ac.flow.engine.NodeDef;
import com.ac.flow.instance.entity.FlowInstance;
import com.ac.flow.instance.mapper.FlowInstanceMapper;
import com.ac.flow.model.entity.FlowModel;
import com.ac.flow.model.service.FlowModelService;
import com.ac.flow.task.TaskSourceType;
import com.ac.flow.task.dto.AddSignReq;
import com.ac.flow.task.dto.ApproveReq;
import com.ac.flow.task.dto.DoneTaskVO;
import com.ac.flow.task.dto.ReturnReq;
import com.ac.flow.task.dto.TaskActionResult;
import com.ac.flow.task.dto.TaskBriefVO;
import com.ac.flow.task.dto.TaskCountVO;
import com.ac.flow.task.dto.TaskQuery;
import com.ac.flow.task.dto.TransferReq;
import com.ac.flow.task.entity.FlowTask;
import com.ac.flow.task.mapper.FlowTaskMapper;
import com.ac.flow.task.service.RecordService;
import com.ac.flow.task.service.TaskService;
import com.ac.message.service.MessageService;
import com.ac.open.callback.OpenCallbackNotifier;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 待办与审批动作实现（PLAN 3.3 第 33-38 号、5.5、5.6）。
 * 每个动作 = 一个事务：前置校验 → 条件更新 → 写记录 → 推进。
 */
@Service
public class TaskServiceImpl implements TaskService {

    private static final Logger log = LoggerFactory.getLogger(TaskServiceImpl.class);
    private static final int MAX_OPINION = 500;
    /** flow_task.task_status=3：已转办（原处理人待办消失）。 */
    private static final int TASK_STATUS_TRANSFERRED = 3;
    /** 转办 / 加签任务没有可继承的 due_time 时的缺省到期时长（小时）。 */
    private static final int DEFAULT_DUE_HOURS = 24;
    private static final String SIGN_TYPE_AFTER = "AFTER";
    private static final String SIGN_TYPE_BEFORE = "BEFORE";

    private final FlowTaskMapper flowTaskMapper;
    private final FlowInstanceMapper flowInstanceMapper;
    private final FlowModelService flowModelService;
    private final RecordService recordService;
    private final FlowEngine flowEngine;
    private final ApproverResolver approverResolver;
    private final UserDirectory userDirectory;
    private final DelegateService delegateService;
    private final OpenCallbackNotifier callbackNotifier;
    private final MessageService messageService;

    public TaskServiceImpl(FlowTaskMapper flowTaskMapper, FlowInstanceMapper flowInstanceMapper,
                           FlowModelService flowModelService, RecordService recordService,
                           FlowEngine flowEngine, ApproverResolver approverResolver,
                           UserDirectory userDirectory, DelegateService delegateService,
                           OpenCallbackNotifier callbackNotifier, MessageService messageService) {
        this.flowTaskMapper = flowTaskMapper;
        this.flowInstanceMapper = flowInstanceMapper;
        this.flowModelService = flowModelService;
        this.recordService = recordService;
        this.flowEngine = flowEngine;
        this.approverResolver = approverResolver;
        this.userDirectory = userDirectory;
        this.delegateService = delegateService;
        this.callbackNotifier = callbackNotifier;
        this.messageService = messageService;
    }

    @Override
    public PageResult<TaskBriefVO> pageTodo(TaskQuery query) {
        CurrentUser user = requireUser();
        TaskQuery condition = query == null ? new TaskQuery() : query;
        Page<TaskBriefVO> page = PageUtils.page(condition.getPageNum(), condition.getPageSize());
        long pageNum = page.getCurrent();
        long pageSize = page.getSize();
        String kw = isBlank(condition.getKeyword()) ? null : "%" + condition.getKeyword().trim() + "%";
        String flowCode = isBlank(condition.getFlowCode()) ? null : condition.getFlowCode().trim();
        Integer timeoutOnly = condition.getTimeoutOnly();
        // P0-1：计数与列表拆成两条 SQL，每请求只数一次：
        // 计数只走 flow_task 的 (assignee_id, task_status) 索引，不再每请求做 flow_task ⋈ flow_instance 的全量连表计数；
        // 列表带 LIMIT/OFFSET，先按索引顺序取页内 10 行，再回表连 flow_instance 取展示字段。
        long total = flowTaskMapper.countTodoPage(user.getId(), flowCode, kw, timeoutOnly);
        long offset = (pageNum - 1L) * pageSize;
        List<TaskBriefVO> list = new ArrayList<TaskBriefVO>();
        if (total > 0L && offset < total) {
            list = flowTaskMapper.pageTodoList(user.getId(), flowCode, kw, timeoutOnly, pageSize, offset);
        }
        return new PageResult<TaskBriefVO>(list, total, pageNum, pageSize);
    }

    @Override
    public PageResult<DoneTaskVO> pageDone(TaskQuery query) {
        CurrentUser user = requireUser();
        TaskQuery condition = query == null ? new TaskQuery() : query;
        Page<DoneTaskVO> page = PageUtils.page(condition.getPageNum(), condition.getPageSize());
        String kw = isBlank(condition.getKeyword()) ? null : "%" + condition.getKeyword().trim() + "%";
        String flowCode = isBlank(condition.getFlowCode()) ? null : condition.getFlowCode().trim();
        // P2：按任务处理时间（handle_time）过滤，yyyy-MM-dd，两端都含当日；不传保持原行为
        LocalDateTime startTime = parseDay(condition.getStartTime(), "开始日期", false);
        LocalDateTime endTime = parseDay(condition.getEndTime(), "结束日期", true);
        IPage<DoneTaskVO> result = flowTaskMapper.pageDone(page, user.getId(), flowCode, kw, startTime, endTime);
        return new PageResult<DoneTaskVO>(result.getRecords(), result.getTotal(), result.getCurrent(),
                result.getSize());
    }

    @Override
    public TaskCountVO count() {
        CurrentUser user = requireUser();
        return new TaskCountVO(Integer.valueOf(flowTaskMapper.countTodo(user.getId())));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public TaskActionResult approve(Long taskId, ApproveReq req) {
        CurrentUser user = requireUser();
        String opinion = requireOpinion(req == null ? null : req.getOpinion());
        FlowTask task = requireTask(taskId);
        checkHandler(task, user.getId());
        FlowInstance instance = requireRunningInstance(task.getInstanceId());
        return approveCore(task, instance, opinion, user.getId(), user.getRealName());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public TaskActionResult approveBySystem(Long taskId, String opinion) {
        String value = isBlank(opinion) ? "系统超时自动通过" : opinion.trim();
        if (value.length() > MAX_OPINION) {
            throw invalid("处理意见不能超过 500 字");
        }
        FlowTask task = requireTask(taskId);
        FlowInstance instance = requireRunningInstance(task.getInstanceId());
        log.info("[task] 系统自动同意 taskId={} instance={} assignee={}({}) 意见={}", taskId,
                instance.getInstanceNo(), task.getAssigneeId(), task.getAssigneeName(), value);
        // 操作人取当前处理人（记录可追溯到「谁的任务被系统自动通过」），姓名标注为系统动作
        return approveCore(task, instance, value, task.getAssigneeId(), "系统超时自动");
    }

    /**
     * 同意核心：人工 approve 与超时 AUTO_APPROVE 共用同一套逻辑（没有第二套状态机）。
     * 并发安全由 handleTask 的条件更新（WHERE task_status = 0）保证：影响 0 行 → 61004。
     */
    private TaskActionResult approveCore(FlowTask task, FlowInstance instance, String opinion,
                                         Long operatorId, String operatorName) {
        int rows = flowTaskMapper.handleTask(task.getId(), Integer.valueOf(1), LocalDateTime.now(), opinion,
                operatorId);
        if (rows == 0) {
            throw new BizException(ResultCode.TASK_HANDLED.getCode(), "任务已处理");
        }
        recordService.write(instance.getId(), task.getId(), task.getNodeCode(), task.getNodeName(), "APPROVE",
                operatorId, operatorName, opinion, null);
        FlowDsl dsl = requireDsl(instance);
        NodeDef node = dsl.node(task.getNodeCode());
        if (node == null) {
            throw new BizException(ResultCode.NEXT_NODE_FAILED.getCode(),
                    "下一节点解析失败：节点不存在 " + task.getNodeCode());
        }
        // 前加签任务被同意：先尝试把「本人任务」从等待态 6 恢复为待办 0。
        // 判定口径放在父任务上：本节点该父任务还有任何前加签待办 → 继续等待；全部处理完 → 恢复。
        // 恢复后父任务重新计入待办数，节点自然不会在本方法里提前推进，而是等本人处理完再走。
        boolean beforeSignTask = isBeforeSignTask(task);
        if (beforeSignTask) {
            restoreWaitingParent(instance, task);
        }
        boolean nodeCompleted;
        boolean addSignTask = isAddSignTask(task);
        if (addSignTask || "ALL".equalsIgnoreCase(task.getSignMode())) {
            // 会签节点、以及任何「加签任务」的同意：同节点只要还有任何待处理任务（主任务或其它加签任务），
            // 节点就未完成、实例当前节点不变。加签任务必须走这条，不能走下面的「或签失效」分支——
            // 否则后加签人先于主处理人处理时，会把主任务置为 5（已失效）并让流程提前推进。
            nodeCompleted = countUnfinishedAtNode(instance, task.getNodeCode()) == 0;
        } else {
            // 或签：失效同节点其它「普通」待办（保留加签待办，含「委托后派给受托人」的加签任务），
            // 节点完成的判定口径 = 该节点再无任何待处理/等待中任务 —— 即「主任务已同意 + 全部加签任务已处理」才推进。
            // 这就是加签「流程何时继续」的唯一判断点，没有另造并行分支或旁路状态机。
            flowTaskMapper.invalidatePendingNormalAtNode(instance.getId(), task.getNodeCode());
            nodeCompleted = countUnfinishedAtNode(instance, task.getNodeCode()) == 0;
        }
        if (!nodeCompleted) {
            return new TaskActionResult(instance.getStatus(), instance.getCurrentNodeCode(),
                    instance.getCurrentNodeName());
        }
        com.ac.flow.engine.AdvanceResult result = flowEngine.advance(instance, dsl, task.getNodeCode());
        log.info("[task] 同意 taskId={} instance={} -> status={} node={}", task.getId(),
                instance.getInstanceNo(), result.getInstanceStatus(), result.getCurrentNodeCode());
        return new TaskActionResult(result.getInstanceStatus(), result.getCurrentNodeCode(),
                result.getCurrentNodeName());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public TaskActionResult reject(Long taskId, ApproveReq req) {
        CurrentUser user = requireUser();
        String opinion = requireOpinion(req == null ? null : req.getOpinion());
        FlowTask task = requireTask(taskId);
        checkHandler(task, user.getId());
        FlowInstance instance = requireRunningInstance(task.getInstanceId());
        int rows = flowTaskMapper.handleTask(task.getId(), Integer.valueOf(2), LocalDateTime.now(), opinion,
                user.getId());
        if (rows == 0) {
            throw new BizException(ResultCode.TASK_HANDLED.getCode(), "任务已处理");
        }
        recordService.write(instance.getId(), task.getId(), task.getNodeCode(), task.getNodeName(), "REJECT",
                user.getId(), user.getRealName(), opinion, null);
        LocalDateTime now = LocalDateTime.now();
        int closed = flowInstanceMapper.close(instance.getId(), Integer.valueOf(3), now,
                FlowEngine.durationSeconds(instance.getStartTime(), now));
        if (closed == 0) {
            throw new BizException(ResultCode.FLOW_STATUS_ILLEGAL.getCode(), "流程状态不允许操作：实例已结束");
        }
        flowTaskMapper.invalidatePendingByInstance(instance.getId());
        // 拒绝（status=3）属于实例结束，触发开放平台回调（异步、异常吞掉，不影响主流程）
        callbackNotifier.instanceFinished(instance.getId());
        // 站内信：审批结果（已拒绝）给发起人（best-effort）
        messageService.sendResult(instance, 3);
        log.info("[task] 拒绝 taskId={} instance={}", task.getId(), instance.getInstanceNo());
        return new TaskActionResult(Integer.valueOf(3));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public TaskActionResult returnTask(Long taskId, ReturnReq req) {
        CurrentUser user = requireUser();
        String opinion = requireOpinion(req == null ? null : req.getOpinion());
        String targetNodeCode = req == null ? null : req.getTargetNodeCode();
        if (isBlank(targetNodeCode)) {
            throw invalid("退回目标节点不能为空");
        }
        String target = targetNodeCode.trim();
        FlowTask task = requireTask(taskId);
        checkHandler(task, user.getId());
        FlowInstance instance = requireRunningInstance(task.getInstanceId());
        FlowDsl dsl = requireDsl(instance);
        NodeDef targetNode = dsl.node(target);
        if (targetNode == null || !"approval".equals(targetNode.getNodeType())) {
            throw new BizException(ResultCode.RETURN_TARGET_ILLEGAL.getCode(),
                    "退回目标非法：目标不是审批节点 " + target);
        }
        List<String> completed = recordService.completedApprovalNodes(instance.getId());
        if (!completed.contains(target)) {
            throw new BizException(ResultCode.RETURN_TARGET_ILLEGAL.getCode(),
                    "退回目标非法：目标节点不在已完成节点集 " + target);
        }
        if (Boolean.FALSE.equals(targetNode.getAllowReturn())) {
            throw new BizException(ResultCode.RETURN_TARGET_ILLEGAL.getCode(),
                    "退回目标非法：节点不允许退回 " + target);
        }
        int rows = flowTaskMapper.handleTask(task.getId(), Integer.valueOf(4), LocalDateTime.now(), opinion,
                user.getId());
        if (rows == 0) {
            throw new BizException(ResultCode.TASK_HANDLED.getCode(), "任务已处理");
        }
        flowTaskMapper.invalidatePendingAtNode(instance.getId(), task.getNodeCode());
        recordService.write(instance.getId(), task.getId(), task.getNodeCode(), task.getNodeName(), "RETURN",
                user.getId(), user.getRealName(), opinion, target);
        List<UserRef> approvers = approverResolver.resolve(targetNode.getApproverRule(), instance, target);
        flowEngine.createTasks(instance, targetNode, approvers);
        flowEngine.moveToNode(instance, targetNode);
        log.info("[task] 退回 taskId={} instance={} -> {}", task.getId(), instance.getInstanceNo(), target);
        return new TaskActionResult(Integer.valueOf(1), targetNode.getNodeCode(),
                targetNode.getNodeName() == null ? targetNode.getNodeCode() : targetNode.getNodeName());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public TaskActionResult transfer(Long taskId, TransferReq req) {
        CurrentUser user = requireUser();
        Long assigneeId = req == null ? null : req.getAssigneeId();
        if (assigneeId == null) {
            throw invalid("转办对象不能为空");
        }
        String opinion = normalizeOpinion(req == null ? null : req.getOpinion(), "转办");
        FlowTask task = requireTask(taskId);
        // 61003 非当前处理人 / 61004 任务已处理（转办要求任务仍是 status=0 待处理）
        checkHandler(task, user.getId());
        FlowInstance instance = requireRunningInstance(task.getInstanceId());
        if (assigneeId.equals(user.getId())) {
            throw invalid("不能转办给自己");
        }
        return transferCore(task, instance, assigneeId, opinion, user.getId(), user.getRealName());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public TaskActionResult transferBySystem(Long taskId, Long assigneeId, String opinion) {
        String value = isBlank(opinion) ? "系统超时自动转办" : opinion.trim();
        if (value.length() > MAX_OPINION) {
            throw invalid("备注不能超过 500 字");
        }
        FlowTask task = requireTask(taskId);
        FlowInstance instance = requireRunningInstance(task.getInstanceId());
        if (task.getTaskStatus() == null || task.getTaskStatus().intValue() != 0) {
            throw new BizException(ResultCode.TASK_HANDLED.getCode(), "任务已处理");
        }
        log.info("[task] 系统自动转办 taskId={} instance={} assignee={} 意见={}", taskId,
                instance.getInstanceNo(), assigneeId, value);
        return transferCore(task, instance, assigneeId, value, task.getAssigneeId(), "系统超时自动");
    }

    /**
     * 转办核心：人工 transfer 与超时 TRANSFER_LEADER 共用。
     * 目标用户当前若有生效中委托，新任务同样直接派给其受托人（source_type=DELEGATE）。
     */
    private TaskActionResult transferCore(FlowTask task, FlowInstance instance, Long assigneeId, String opinion,
                                          Long operatorId, String operatorName) {
        if (assigneeId == null) {
            throw invalid("转办对象不能为空");
        }
        if (assigneeId.equals(task.getAssigneeId())) {
            throw invalid("不能转办给自己");
        }
        // 转办对象必须存在且启用：40400 不存在 / 40102 已停用
        UserRef target = requireEnabledUser(assigneeId, "转办对象");
        LocalDateTime now = LocalDateTime.now();
        DelegateTarget delegated = delegateService.applyDelegate(target, instance.getFlowCode(), now);
        UserRef assignee = delegated == null ? target : delegated.getAssignee();
        // 条件更新（WHERE task_status = 0）：影响 0 行说明任务已被处理 / 已被转办 → 61004，天然防并发双转办
        int rows = flowTaskMapper.handleTask(task.getId(), Integer.valueOf(TASK_STATUS_TRANSFERRED), now, opinion,
                operatorId);
        if (rows == 0) {
            throw new BizException(ResultCode.TASK_HANDLED.getCode(), "任务已处理");
        }
        FlowTask transferTask = new FlowTask();
        transferTask.setInstanceId(task.getInstanceId());
        transferTask.setInstanceNo(task.getInstanceNo());
        transferTask.setNodeCode(task.getNodeCode());
        transferTask.setNodeName(task.getNodeName());
        transferTask.setNodeType(task.getNodeType());
        transferTask.setTaskStatus(Integer.valueOf(0));
        transferTask.setAssigneeId(assignee.getId());
        transferTask.setAssigneeName(assignee.getRealName());
        transferTask.setSignMode(task.getSignMode());
        transferTask.setSortNo(task.getSortNo());
        transferTask.setSourceType(Integer.valueOf(delegated == null
                ? TaskSourceType.TRANSFER : TaskSourceType.DELEGATE));
        transferTask.setSourceTaskId(task.getId());
        if (delegated != null) {
            transferTask.setOriginalAssigneeId(target.getId());
            transferTask.setOriginalAssigneeName(target.getRealName());
        }
        // 前缀加签任务被转办后，接手人仍是「前加签」环节：继承 sign_type，父任务恢复判定才能继续生效
        transferTask.setSignType(task.getSignType());
        transferTask.setCreateTime(now);
        transferTask.setDueTime(task.getDueTime() == null ? now.plusHours(DEFAULT_DUE_HOURS) : task.getDueTime());
        transferTask.setTimeoutFlag(Integer.valueOf(0));
        flowTaskMapper.insert(transferTask);
        // 站内信：转办后给新处理人发待办提醒（best-effort；目标人有生效委托时发给实际受托人 assignee）
        messageService.sendTodo(instance, transferTask.getNodeName(), assignee.getId());
        recordService.write(instance.getId(), task.getId(), task.getNodeCode(), task.getNodeName(), "TRANSFER",
                operatorId, operatorName, opinion, null);
        log.info("[task] 转办 taskId={} -> newTaskId={} assignee={}({}) instance={}", task.getId(),
                transferTask.getId(), assignee.getId(), assignee.getRealName(), instance.getInstanceNo());
        return new TaskActionResult(instance.getStatus(), instance.getCurrentNodeCode(),
                instance.getCurrentNodeName());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public TaskActionResult addSign(Long taskId, AddSignReq req) {
        CurrentUser user = requireUser();
        String signType = req == null || isBlank(req.getSignType())
                ? SIGN_TYPE_AFTER : req.getSignType().trim().toUpperCase();
        // 前加签（BEFORE）已实现：加签任务先于本人处理；其它未支持的加签形态仍然明确拒绝（40001）
        boolean before = SIGN_TYPE_BEFORE.equals(signType);
        if (!before && !SIGN_TYPE_AFTER.equals(signType)) {
            throw invalid("加签类型不支持：" + (req == null ? null : req.getSignType()));
        }
        List<Long> assigneeIds = req == null ? null : req.getAssigneeIds();
        if (assigneeIds == null || assigneeIds.isEmpty()) {
            throw invalid("加签人不能为空");
        }
        FlowTask task = requireTask(taskId);
        // 61003 非当前处理人 / 61004 任务已处理
        checkHandler(task, user.getId());
        FlowInstance instance = requireRunningInstance(task.getInstanceId());
        String opinion = normalizeOpinion(req.getOpinion(), before ? "前加签" : "加签");
        List<Long> normalized = new ArrayList<Long>();
        for (Long id : assigneeIds) {
            if (id == null) {
                throw invalid("加签人不能为空");
            }
            if (!normalized.contains(id)) {
                normalized.add(id);
            }
        }
        for (Long id : normalized) {
            if (id.equals(user.getId())) {
                throw invalid("不能加签给自己");
            }
            // 同一节点同一人只允许加签一次（含此前已加签、已被失效的任务）→ 重复加签 40001
            if (flowTaskMapper.countByInstanceNodeAssignee(instance.getId(), task.getNodeCode(), id) > 0) {
                throw invalid("重复加签：用户 " + id + " 在该节点已有任务");
            }
        }
        List<UserRef> signers = new ArrayList<UserRef>();
        for (Long id : normalized) {
            signers.add(requireEnabledUser(id, "加签人"));
        }
        LocalDateTime now = LocalDateTime.now();
        int sortNo = task.getSortNo() == null ? 1 : task.getSortNo().intValue();
        if (before) {
            // 前加签：本人任务先进入等待态 6（本人待办立刻消失、不可再办），再为每位加签人建待办。
            // 条件更新保证并发安全：影响 0 行说明任务已被处理/已转办 → 61004。
            int rows = flowTaskMapper.markWaiting(task.getId());
            if (rows == 0) {
                throw new BizException(ResultCode.TASK_HANDLED.getCode(), "任务已处理");
            }
        }
        for (UserRef signer : signers) {
            // 委托（需求 4.6.4）：加签人当前有生效中委托时，加签任务直接派给受托人；
            // sign_type 仍然写入（前加签恢复父任务、加签完成判定都依赖它），source_type 标记 DELEGATE。
            DelegateTarget delegated = delegateService.applyDelegate(signer, instance.getFlowCode(), now);
            UserRef assignee = delegated == null ? signer : delegated.getAssignee();
            FlowTask signTask = new FlowTask();
            signTask.setInstanceId(task.getInstanceId());
            signTask.setInstanceNo(task.getInstanceNo());
            signTask.setNodeCode(task.getNodeCode());
            signTask.setNodeName(task.getNodeName());
            signTask.setNodeType(task.getNodeType());
            signTask.setTaskStatus(Integer.valueOf(0));
            signTask.setAssigneeId(assignee.getId());
            signTask.setAssigneeName(assignee.getRealName());
            signTask.setSignMode(task.getSignMode());
            signTask.setSortNo(Integer.valueOf(sortNo));
            signTask.setSourceType(Integer.valueOf(delegated == null
                    ? TaskSourceType.ADD_SIGN : TaskSourceType.DELEGATE));
            signTask.setSourceTaskId(task.getId());
            if (delegated != null) {
                signTask.setOriginalAssigneeId(signer.getId());
                signTask.setOriginalAssigneeName(signer.getRealName());
            }
            // BEFORE / AFTER 都写进 sign_type：详情页可区分方向，前加签恢复父任务的判定也靠它
            signTask.setSignType(signType);
            signTask.setCreateTime(now);
            signTask.setDueTime(task.getDueTime() == null ? now.plusHours(DEFAULT_DUE_HOURS) : task.getDueTime());
            signTask.setTimeoutFlag(Integer.valueOf(0));
            flowTaskMapper.insert(signTask);
            // 站内信：加签后给新加签人发待办提醒（best-effort；目标人有生效委托时发给实际受托人 assignee）
            messageService.sendTodo(instance, signTask.getNodeName(), assignee.getId());
        }
        recordService.write(instance.getId(), task.getId(), task.getNodeCode(), task.getNodeName(), "ADD_SIGN",
                user.getId(), user.getRealName(), opinion, null);
        log.info(before
                        ? "[task] 前加签 taskId={} instance={} node={} signers={}"
                        + "（本人任务置等待 6，全部前加签处理完后恢复 0 再本人处理）"
                        : "[task] 后加签 taskId={} instance={} node={} signers={}"
                        + "（主任务同意后仍需全部加签任务处理完，节点才推进）",
                task.getId(), instance.getInstanceNo(), task.getNodeCode(), normalized);
        return new TaskActionResult(instance.getStatus(), instance.getCurrentNodeCode(),
                instance.getCurrentNodeName());
    }

    /**
     * 转办 / 加签的目标用户校验：不存在 → 40400；已停用 → 40102；返回其 id 与姓名用于落库。
     */
    private UserRef requireEnabledUser(Long userId, String label) {
        if (userId == null) {
            throw invalid(label + "不能为空");
        }
        Integer status = userDirectory.userStatus(userId);
        if (status == null) {
            throw new BizException(ResultCode.NOT_FOUND, label + "不存在：" + userId);
        }
        if (status.intValue() != 1) {
            throw new BizException(ResultCode.ACCOUNT_DISABLED, label + "已停用：" + userId);
        }
        List<UserRef> users = userDirectory.findEnabledUsersByIds(Collections.singletonList(userId));
        if (users.isEmpty()) {
            throw new BizException(ResultCode.ACCOUNT_DISABLED, label + "已停用：" + userId);
        }
        return users.get(0);
    }

    /** 备注归一：空 → 动作默认文案；超 500 字 → 40001（flow_record.opinion 列宽 500）。 */
    private String normalizeOpinion(String opinion, String fallback) {
        String value = isBlank(opinion) ? fallback : opinion.trim();
        if (value.length() > MAX_OPINION) {
            throw invalid("备注不能超过 500 字");
        }
        return value;
    }

    /**
     * 是否为加签产生的任务（含前/后加签）。
     * 直接加签任务 source_type=ADD_SIGN；委托后派给受托人的加签任务 source_type=DELEGATE，
     * 但 sign_type 一定非空（BEFORE/AFTER），因此两者都要认，否则加签任务会被当成普通任务提前推进节点。
     */
    private boolean isAddSignTask(FlowTask task) {
        if (task.getSourceType() != null && task.getSourceType().intValue() == TaskSourceType.ADD_SIGN) {
            return true;
        }
        return task.getSignType() != null && !task.getSignType().trim().isEmpty();
    }

    /** 是否为前加签任务：sign_type=BEFORE（转办加签件会继承该标记，因此不依赖 source_type）。 */
    private boolean isBeforeSignTask(FlowTask task) {
        return SIGN_TYPE_BEFORE.equals(task.getSignType());
    }

    /**
     * 节点「未完成」口径 = 待处理（0）+ 等待中（6）。
     * 只数 0 会在前加签期间漏掉等待中的父任务，导致加签人一同意流程就提前推进。
     */
    private int countUnfinishedAtNode(FlowInstance instance, String nodeCode) {
        return flowTaskMapper.countPendingAtNode(instance.getId(), nodeCode)
                + flowTaskMapper.countWaitingAtNode(instance.getId(), nodeCode);
    }

    /**
     * 前加签任务的同意：该父任务下已无待处理的前加签任务时，把父任务 6 → 0 交还本人处理。
     * 父任务不存在 / 已不在等待态（例如实例已被终止、节点已退回）时什么都不做，由调用方按普通口径判定。
     */
    private void restoreWaitingParent(FlowInstance instance, FlowTask signTask) {
        Long parentTaskId = signTask.getSourceTaskId();
        if (parentTaskId == null) {
            return;
        }
        FlowTask parent = flowTaskMapper.selectById(parentTaskId);
        if (parent == null || parent.getTaskStatus() == null || parent.getTaskStatus().intValue() != 6) {
            return;
        }
        if (flowTaskMapper.countPendingBeforeSignChildren(instance.getId(), signTask.getNodeCode(), parentTaskId) > 0) {
            log.info("[task] 前加签任务 {} 同意后仍有同父任务的前加签待办，父任务 {} 继续等待 6",
                    signTask.getId(), parentTaskId);
            return;
        }
        int rows = flowTaskMapper.restoreWaitingTask(parentTaskId);
        if (rows > 0) {
            log.info("[task] 前加签全部处理完，父任务 {} 恢复待办（6 → 0）instance={} node={}",
                    parentTaskId, instance.getInstanceNo(), signTask.getNodeCode());
        }
    }

    private void checkHandler(FlowTask task, Long userId) {
        if (!userId.equals(task.getAssigneeId())) {
            throw new BizException(ResultCode.NOT_ASSIGNEE.getCode(), "非当前处理人");
        }
        if (task.getTaskStatus() == null || task.getTaskStatus().intValue() != 0) {
            throw new BizException(ResultCode.TASK_HANDLED.getCode(), "任务已处理");
        }
    }

    private FlowInstance requireRunningInstance(Long instanceId) {
        FlowInstance instance = instanceId == null ? null : flowInstanceMapper.selectById(instanceId);
        if (instance == null) {
            throw new BizException(ResultCode.NOT_FOUND, "审批单不存在或已被删除");
        }
        if (instance.getStatus() == null || instance.getStatus().intValue() != 1) {
            throw new BizException(ResultCode.FLOW_STATUS_ILLEGAL.getCode(),
                    "流程状态不允许操作：实例当前状态为 " + instance.getStatus());
        }
        return instance;
    }

    private FlowDsl requireDsl(FlowInstance instance) {
        // 在途实例锁定发起时的 flowVersion：优先取 flow_model_version 快照，取不到回退当前模型
        return flowModelService.getDslForInstance(instance.getFlowCode(), instance.getFlowVersion());
    }

    private FlowTask requireTask(Long taskId) {
        FlowTask task = taskId == null ? null : flowTaskMapper.selectById(taskId);
        if (task == null) {
            throw new BizException(ResultCode.NOT_FOUND, "任务不存在");
        }
        return task;
    }

    private String requireOpinion(String opinion) {
        if (isBlank(opinion)) {
            throw invalid("处理意见不能为空");
        }
        String trimmed = opinion.trim();
        if (trimmed.length() > MAX_OPINION) {
            throw invalid("处理意见不能超过 500 字");
        }
        return trimmed;
    }

    private CurrentUser requireUser() {
        CurrentUser user = UserContext.get();
        if (user == null || user.getId() == null) {
            throw new BizException(ResultCode.UNAUTHORIZED);
        }
        return user;
    }

    /**
     * 解析 yyyy-MM-dd：endExclusive=true 时返回「次日 00:00」，供 handle_time &lt; end 实现含当日。
     * 空值返回 null（不过滤）；格式非法返回 40001。
     */
    private LocalDateTime parseDay(String value, String label, boolean endExclusive) {
        if (isBlank(value)) {
            return null;
        }
        try {
            LocalDate day = LocalDate.parse(value.trim(), DateTimeFormatter.ISO_LOCAL_DATE);
            return (endExclusive ? day.plusDays(1) : day).atStartOfDay();
        } catch (DateTimeParseException e) {
            throw invalid(label + "格式应为 yyyy-MM-dd");
        }
    }

    private boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }

    private BizException invalid(String detail) {
        return new BizException(ResultCode.PARAM_INVALID.getCode(), "参数校验失败：" + detail);
    }
}
