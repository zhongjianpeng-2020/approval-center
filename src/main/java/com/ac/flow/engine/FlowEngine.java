package com.ac.flow.engine;

import com.ac.common.directory.UserRef;
import com.ac.common.util.JsonUtils;
import com.ac.common.web.BizException;
import com.ac.common.web.ResultCode;
import com.ac.flow.callback.FlowCallbackNotifier;
import com.ac.flow.cc.entity.FlowCc;
import com.ac.flow.cc.mapper.FlowCcMapper;
import com.ac.flow.delegate.service.DelegateService;
import com.ac.flow.delegate.DelegateTarget;
import com.ac.flow.instance.entity.FlowInstance;
import com.ac.flow.instance.mapper.FlowInstanceMapper;
import com.ac.flow.task.TaskSourceType;
import com.ac.flow.task.entity.FlowTask;
import com.ac.flow.task.mapper.FlowTaskMapper;
import com.ac.message.service.MessageService;
import com.ac.open.callback.OpenCallbackNotifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * 流程引擎（PLAN 5.1 / 5.4）：任务表驱动，advance 从某节点向下走到「审批节点（生成任务）或 end」。
 * 引擎只做流转与落库，事务边界在 Service 上。
 */
@Component
public class FlowEngine {

    private static final Logger log = LoggerFactory.getLogger(FlowEngine.class);
    private static final int MAX_HOPS = 50;
    private static final int DEFAULT_DUE_HOURS = 24;

    private final FlowTaskMapper flowTaskMapper;
    private final FlowInstanceMapper flowInstanceMapper;
    private final FlowCcMapper flowCcMapper;
    private final ApproverResolver approverResolver;
    private final ConditionEvaluator conditionEvaluator;
    private final DelegateService delegateService;
    private final OpenCallbackNotifier callbackNotifier;
    private final FlowCallbackNotifier flowCallbackNotifier;
    private final MessageService messageService;

    public FlowEngine(FlowTaskMapper flowTaskMapper, FlowInstanceMapper flowInstanceMapper,
                      FlowCcMapper flowCcMapper, ApproverResolver approverResolver,
                      ConditionEvaluator conditionEvaluator, DelegateService delegateService,
                      OpenCallbackNotifier callbackNotifier, FlowCallbackNotifier flowCallbackNotifier,
                      MessageService messageService) {
        this.flowTaskMapper = flowTaskMapper;
        this.flowInstanceMapper = flowInstanceMapper;
        this.flowCcMapper = flowCcMapper;
        this.approverResolver = approverResolver;
        this.conditionEvaluator = conditionEvaluator;
        this.delegateService = delegateService;
        this.callbackNotifier = callbackNotifier;
        this.flowCallbackNotifier = flowCallbackNotifier;
        this.messageService = messageService;
    }

    /**
     * 从 fromNodeCode 推进：start/cc/callback 自动通过继续、condition 选边、approval 生成任务、end 结束。
     * callback 只写 flow_callback_log 并异步发 HTTP（notifier 内部吞异常、事务提交后发送），不生成任务/审批记录。
     */
    public AdvanceResult advance(FlowInstance instance, FlowDsl dsl, String fromNodeCode) {
        Map<String, Object> formData = JsonUtils.parseMap(instance.getFormDataJson());
        NodeDef from = dsl.node(fromNodeCode);
        if (from == null) {
            throw new BizException(ResultCode.NEXT_NODE_FAILED.getCode(),
                    "下一节点解析失败：节点不存在 " + fromNodeCode);
        }
        // fromNodeCode 是「刚完成的节点」，推进必须从它的后继开始，否则会重复生成当前节点任务
        String current = nextNodeCode(dsl, from, instance, formData);
        for (int hop = 1; hop <= MAX_HOPS; hop++) {
            NodeDef node = dsl.node(current);
            if (node == null) {
                throw new BizException(ResultCode.NEXT_NODE_FAILED.getCode(),
                        "下一节点解析失败：节点不存在 " + current);
            }
            String type = node.getNodeType() == null ? "" : node.getNodeType().trim();
            if ("end".equals(type)) {
                return complete(instance, node);
            }
            if ("approval".equals(type)) {
                List<UserRef> approvers = approverResolver.resolve(node.getApproverRule(), instance, node.getNodeCode());
                createTasks(instance, node, approvers);
                int rows = flowInstanceMapper.updateCurrentNode(instance.getId(), node.getNodeCode(), nodeName(node));
                if (rows == 0) {
                    throw new BizException(ResultCode.FLOW_STATUS_ILLEGAL.getCode(),
                            "流程状态不允许操作：实例不在审批中");
                }
                instance.setCurrentNodeCode(node.getNodeCode());
                instance.setCurrentNodeName(nodeName(node));
                log.info("[engine] 实例 {} 进入审批节点 {}（{}）", instance.getInstanceNo(), node.getNodeCode(),
                        nodeName(node));
                return new AdvanceResult(instance.getStatus(), node.getNodeCode(), nodeName(node));
            }
            if ("condition".equals(type)) {
                current = conditionEvaluator.nextNodeCode(dsl, node, instance, formData);
                continue;
            }
            if ("cc".equals(type)) {
                // 抄送节点：解析抄送人 → 落 flow_cc（不生成 flow_task）→ 自动继续流转，不阻塞流程
                writeCc(instance, node, approverResolver.resolveCc(node.getApproverRule(), instance,
                        node.getNodeCode()));
                current = singleNormalTarget(dsl, node);
                continue;
            }
            if ("callback".equals(type)) {
                // 回调节点：不生成 flow_task / flow_record，只写 flow_callback_log 待发记录；
                // HTTP 由 notifier 在事务提交后异步发送（失败重试走扫描器），这里立即沿唯一 normal 出边继续流转。
                // notifier 内部吞掉所有异常，回调任何失败都不阻塞/不影响主流程。
                flowCallbackNotifier.nodeReached(instance, node);
                current = singleNormalTarget(dsl, node);
                continue;
            }
            // start：空过节点，取唯一 normal 出边继续
            current = singleNormalTarget(dsl, node);
        }
        throw new BizException(ResultCode.NEXT_NODE_FAILED.getCode(),
                "下一节点解析失败：流转跳转超过 " + MAX_HOPS + " 次");
    }

    /** 为目标节点重建任务（退回时使用，PLAN 5.5）。 */
    public void createTasks(FlowInstance instance, NodeDef node, List<UserRef> approvers) {
        LocalDateTime now = LocalDateTime.now();
        int dueHours = node.getDueHours() == null ? DEFAULT_DUE_HOURS : node.getDueHours().intValue();
        String signMode = node.getSignMode() == null ? "ANY" : node.getSignMode().trim().toUpperCase();
        int sortNo = 1;
        for (UserRef user : approvers) {
            // 委托（需求 4.6.4）：处理人当前有生效中委托（流程匹配 + 时间覆盖）时，任务直接派给受托人，
            // 原处理人不再持有该任务；source_type=DELEGATE，原处理人记到 original_assignee_*。
            DelegateTarget delegated = delegateService.applyDelegate(user, instance.getFlowCode(), now);
            UserRef assignee = delegated == null ? user : delegated.getAssignee();
            FlowTask task = new FlowTask();
            task.setInstanceId(instance.getId());
            task.setInstanceNo(instance.getInstanceNo());
            task.setNodeCode(node.getNodeCode());
            task.setNodeName(nodeName(node));
            task.setNodeType("approval");
            task.setTaskStatus(Integer.valueOf(0));
            task.setAssigneeId(assignee.getId());
            task.setAssigneeName(assignee.getRealName());
            task.setSignMode(signMode);
            task.setSortNo(Integer.valueOf(sortNo++));
            task.setSourceType(Integer.valueOf(delegated == null ? TaskSourceType.NORMAL : TaskSourceType.DELEGATE));
            if (delegated != null) {
                task.setOriginalAssigneeId(delegated.getOriginal().getId());
                task.setOriginalAssigneeName(delegated.getOriginal().getRealName());
            }
            task.setCreateTime(now);
            task.setDueTime(now.plusHours(dueHours));
            task.setTimeoutFlag(Integer.valueOf(0));
            flowTaskMapper.insert(task);
            // 站内信：待办提醒（best-effort，MessageService 内部吞掉任何异常，不影响任务与流程）
            messageService.sendTodo(instance, task.getNodeName(), assignee.getId());
        }
    }

    /**
     * 写抄送记录（nodeType=cc）：每个接收人一行，readFlag=0 未读；无人抄送时一条都不写（不阻塞流程）。
     * 同一实例同一抄送节点同一人只推一次——退回后重新经过该节点不重复打扰。
     */
    private void writeCc(FlowInstance instance, NodeDef node, List<UserRef> receivers) {
        if (receivers == null || receivers.isEmpty()) {
            log.info("[engine] 实例 {} 抄送节点 {} 无抄送人，跳过", instance.getInstanceNo(), node.getNodeCode());
            return;
        }
        int written = 0;
        for (UserRef user : receivers) {
            if (flowCcMapper.countByInstanceNodeUser(instance.getId(), node.getNodeCode(), user.getId()) > 0) {
                continue;
            }
            FlowCc cc = new FlowCc();
            cc.setInstanceId(instance.getId());
            cc.setNodeCode(node.getNodeCode());
            cc.setNodeName(nodeName(node));
            cc.setUserId(user.getId());
            cc.setReadFlag(Integer.valueOf(0));
            flowCcMapper.insert(cc);
            written++;
            // 站内信：抄送知会（best-effort）
            messageService.sendCc(instance, nodeName(node), user.getId());
        }
        log.info("[engine] 实例 {} 抄送节点 {}（{}）写入 {} 条抄送记录（不阻塞流转）",
                instance.getInstanceNo(), node.getNodeCode(), nodeName(node), written);
    }

    /** 回写当前节点（退回目标节点时使用）。 */
    public void moveToNode(FlowInstance instance, NodeDef node) {
        int rows = flowInstanceMapper.updateCurrentNode(instance.getId(), node.getNodeCode(), nodeName(node));
        if (rows == 0) {
            throw new BizException(ResultCode.FLOW_STATUS_ILLEGAL.getCode(),
                    "流程状态不允许操作：实例不在审批中");
        }
        instance.setCurrentNodeCode(node.getNodeCode());
        instance.setCurrentNodeName(nodeName(node));
    }

    /** 取节点的后继：condition 走条件选边，其余走唯一 normal 出边。 */
    private String nextNodeCode(FlowDsl dsl, NodeDef node, FlowInstance instance, Map<String, Object> formData) {
        String type = node.getNodeType() == null ? "" : node.getNodeType().trim();
        if ("end".equals(type)) {
            throw new BizException(ResultCode.NEXT_NODE_FAILED.getCode(),
                    "下一节点解析失败：结束节点没有出边 " + node.getNodeCode());
        }
        if ("condition".equals(type)) {
            return conditionEvaluator.nextNodeCode(dsl, node, instance, formData);
        }
        return singleNormalTarget(dsl, node);
    }

    public String singleNormalTarget(FlowDsl dsl, NodeDef node) {
        for (EdgeDef edge : dsl.outEdges(node.getNodeCode())) {
            if ("normal".equals(FlowDsl.edgeTypeOf(edge))) {
                return edge.getTo();
            }
        }
        throw new BizException(ResultCode.NEXT_NODE_FAILED.getCode(),
                "下一节点解析失败：节点 " + node.getNodeCode() + " 缺少 normal 出边");
    }

    private AdvanceResult complete(FlowInstance instance, NodeDef endNode) {
        LocalDateTime endTime = LocalDateTime.now();
        Integer duration = durationSeconds(instance.getStartTime(), endTime);
        int rows = flowInstanceMapper.complete(instance.getId(), endNode.getNodeCode(), nodeName(endNode),
                endTime, duration);
        if (rows == 0) {
            throw new BizException(ResultCode.FLOW_STATUS_ILLEGAL.getCode(),
                    "流程状态不允许操作：实例不在审批中");
        }
        instance.setStatus(Integer.valueOf(2));
        instance.setCurrentNodeCode(endNode.getNodeCode());
        instance.setCurrentNodeName(nodeName(endNode));
        instance.setEndTime(endTime);
        instance.setDurationSeconds(duration);
        // 审批完成回调（open_callback_log + 异步推送）：notifier 内部吞掉异常，主流程不受影响
        callbackNotifier.instanceFinished(instance.getId());
        // 站内信：审批结果（已通过），人工同意与系统超时自动通过都走这里
        messageService.sendResult(instance, 2);
        log.info("[engine] 实例 {} 审批完成", instance.getInstanceNo());
        return new AdvanceResult(Integer.valueOf(2), endNode.getNodeCode(), nodeName(endNode));
    }

    public static Integer durationSeconds(LocalDateTime start, LocalDateTime end) {
        if (start == null || end == null) {
            return Integer.valueOf(0);
        }
        long seconds = Duration.between(start, end).getSeconds();
        return Integer.valueOf(seconds > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) seconds);
    }

    private String nodeName(NodeDef node) {
        return node.getNodeName() == null || node.getNodeName().trim().isEmpty()
                ? node.getNodeCode() : node.getNodeName().trim();
    }
}
