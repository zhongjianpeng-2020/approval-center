package com.ac.flow.instance.service.impl;

import com.ac.common.config.SysConfigService;
import com.ac.common.directory.UserDirectory;
import com.ac.common.directory.UserRef;
import com.ac.common.security.CurrentUser;
import com.ac.common.security.UserContext;
import com.ac.common.util.DateTimeUtils;
import com.ac.common.util.JsonUtils;
import com.ac.common.util.PageUtils;
import com.ac.common.web.BizException;
import com.ac.common.web.PageResult;
import com.ac.common.web.ResultCode;
import com.ac.flow.engine.FlowDsl;
import com.ac.flow.engine.FlowEngine;
import com.ac.flow.engine.NodeDef;
import com.ac.flow.cc.service.CcService;
import com.ac.flow.draft.service.DraftService;
import com.ac.flow.instance.dto.InstanceAdminQuery;
import com.ac.flow.instance.dto.InstanceAdminVO;
import com.ac.flow.instance.dto.InstanceDetailVO;
import com.ac.flow.instance.dto.InstanceMineVO;
import com.ac.flow.instance.dto.InstanceQuery;
import com.ac.flow.instance.dto.InstanceVO;
import com.ac.flow.instance.dto.ReturnableNodeVO;
import com.ac.flow.instance.dto.SubmitReq;
import com.ac.flow.instance.dto.SubmitResp;
import com.ac.flow.instance.entity.FlowInstance;
import com.ac.flow.instance.mapper.FlowInstanceMapper;
import com.ac.flow.instance.service.InstanceService;
import com.ac.flow.model.entity.FlowModel;
import com.ac.flow.model.service.FlowModelService;
import com.ac.flow.task.TaskSourceType;
import com.ac.flow.task.dto.CurrentTaskVO;
import com.ac.flow.task.entity.FlowTask;
import com.ac.flow.task.mapper.FlowTaskMapper;
import com.ac.flow.task.service.RecordService;
import com.ac.message.service.MessageService;
import com.ac.open.callback.OpenCallbackNotifier;
import com.ac.form.entity.FormDef;
import com.ac.form.service.FormDefService;
import com.ac.system.service.DataScope;
import com.ac.system.service.DataScopeService;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 流程实例实现（PLAN 3.3 第 27-32 号、5.4、5.5）。
 */
@Service
public class InstanceServiceImpl implements InstanceService {

    private static final Logger log = LoggerFactory.getLogger(InstanceServiceImpl.class);
    private static final int MAX_DEPT_LEVELS = 5;

    /** 发起时手动追加抄送人的人数上限（需求 4.7）。 */
    private static final int MAX_CC_USERS = 20;

    /** 催办最小间隔（FR-APV-09）：sys_config 键，默认 240 分钟（4 小时）。 */
    private static final String URGE_INTERVAL_KEY = "task.urge.interval.minutes";
    private static final int URGE_INTERVAL_DEFAULT_MINUTES = 240;

    /** 全量审批查询导出上限（P1 FR-RPT-02）：最多 10000 行。 */
    private static final int MAX_EXPORT_ROWS = 10000;

    private final FlowInstanceMapper flowInstanceMapper;
    private final FlowTaskMapper flowTaskMapper;
    private final InstanceNoAllocator instanceNoAllocator;
    private final TransactionTemplate transactionTemplate;
    private final FlowModelService flowModelService;
    private final FormDefService formDefService;
    private final FlowEngine flowEngine;
    private final RecordService recordService;
    private final CcService ccService;
    private final UserDirectory userDirectory;
    private final OpenCallbackNotifier callbackNotifier;
    private final MessageService messageService;
    private final DataScopeService dataScopeService;
    private final SysConfigService sysConfigService;
    private final DraftService draftService;

    public InstanceServiceImpl(FlowInstanceMapper flowInstanceMapper, FlowTaskMapper flowTaskMapper,
                               InstanceNoAllocator instanceNoAllocator, PlatformTransactionManager transactionManager,
                               FlowModelService flowModelService, FormDefService formDefService,
                               FlowEngine flowEngine, RecordService recordService, CcService ccService,
                               UserDirectory userDirectory, OpenCallbackNotifier callbackNotifier,
                               MessageService messageService, DataScopeService dataScopeService,
                               SysConfigService sysConfigService, DraftService draftService) {
        this.flowInstanceMapper = flowInstanceMapper;
        this.flowTaskMapper = flowTaskMapper;
        this.instanceNoAllocator = instanceNoAllocator;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.flowModelService = flowModelService;
        this.formDefService = formDefService;
        this.flowEngine = flowEngine;
        this.recordService = recordService;
        this.ccService = ccService;
        this.userDirectory = userDirectory;
        this.callbackNotifier = callbackNotifier;
        this.messageService = messageService;
        this.dataScopeService = dataScopeService;
        this.sysConfigService = sysConfigService;
        this.draftService = draftService;
    }

    @Override
    public SubmitResp submit(SubmitReq req, String idempotencyKey) {
        // P0-2：号段必须在业务事务之外分配（BizSeqBlockService 内部是 REQUIRES_NEW 的独立短事务）。
        // 关键点：DataSourceTransactionManager 在事务开启时就会占住一条连接，若 submit 本身带
        // @Transactional，再在方法体内开 REQUIRES_NEW，50 并发就会退化成「持连接等连接」的循环等待，
        // 实测把 HikariPool(10) 打满、30 s 拿不到连接（HikariPool-1 Connection is not available）。
        // 因此 submit 不再标注 @Transactional：先取号（不占连接），再显式开启业务事务。
        String instanceNo = instanceNoAllocator.nextInstanceNo();
        return transactionTemplate.execute(status -> doSubmit(req, idempotencyKey, instanceNo));
    }

    /** 发起审批的业务事务体（原 @Transactional 方法体，语义不变：任何异常整体回滚）。 */
    private SubmitResp doSubmit(SubmitReq req, String idempotencyKey, String instanceNo) {
        CurrentUser user = requireUser();
        if (req == null || isBlank(req.getFlowCode())) {
            throw invalid("流程编码不能为空");
        }
        // P1 FR-APV-03：草稿 id 先解析校验（非空且非数字 → 40001），实例创建成功后在事务内清理本人草稿
        Long draftId = parseDraftId(req.getDraftId());
        // 需求 4.7：发起时手动追加抄送人——在实例创建前完成合法性校验（非法 id 直接 40001，一条记录都不落）
        List<Long> ccUserIds = normalizeCcUsers(req.getCcUsers());
        // 1) 流程发布态（61001）
        FlowModel model = flowModelService.getPublishedByCode(req.getFlowCode());
        if (model == null) {
            throw new BizException(ResultCode.FLOW_NOT_PUBLISHED.getCode(),
                    "流程未发布或已停用：" + req.getFlowCode());
        }
        FormDef form = formDefService.getByCode(model.getFormCode());
        if (form == null || form.getStatus() == null || form.getStatus().intValue() != 1) {
            throw new BizException(ResultCode.FLOW_NOT_PUBLISHED.getCode(),
                    "流程未发布或已停用：绑定的表单不可用 " + model.getFormCode());
        }
        // 2) 表单必填 / 类型 / 长度（40001）
        Map<String, Object> formData = req.getFormData() == null
                ? new LinkedHashMap<String, Object>() : req.getFormData();
        formDefService.validateFormData(form.getSchemaJson(), formData);
        String formDataJson = JsonUtils.toJson(formData);
        // 幂等：同发起人 + 同流程 + 同表单数据 + 60 秒内直接返回已有实例
        if (!isBlank(idempotencyKey)) {
            FlowInstance exist = flowInstanceMapper.selectRecentDuplicate(user.getId(), model.getFlowCode(),
                    formDataJson, LocalDateTime.now().minusSeconds(60));
            if (exist != null) {
                log.info("[instance] 幂等命中 instanceNo={}", exist.getInstanceNo());
                return new SubmitResp(exist.getId(), exist.getInstanceNo(), exist.getStatus());
            }
        }
        FlowDsl dsl;
        try {
            dsl = FlowDsl.parse(model.getNodeJson());
        } catch (RuntimeException e) {
            throw new BizException(ResultCode.FLOW_DEF_ILLEGAL.getCode(),
                    "流程定义非法：JSON 无法解析（" + e.getMessage() + "）");
        }
        NodeDef startNode = dsl.node(dsl.getStartNode());
        if (startNode == null) {
            throw new BizException(ResultCode.NEXT_NODE_FAILED.getCode(),
                    "下一节点解析失败：startNode 不存在 " + dsl.getStartNode());
        }
        String title = isBlank(req.getTitle())
                ? form.getFormName() + "（" + user.getRealName() + "）" : req.getTitle().trim();
        LocalDateTime now = LocalDateTime.now();
        FlowInstance instance = new FlowInstance();
        instance.setInstanceNo(instanceNo);
        instance.setFlowCode(model.getFlowCode());
        instance.setFlowName(model.getFlowName());
        instance.setFlowVersion(model.getVersionNo());
        instance.setFormCode(form.getFormCode());
        instance.setFormVersion(form.getVersionNo());
        instance.setTitle(title);
        instance.setFormDataJson(formDataJson);
        instance.setFormSchemaJson(form.getSchemaJson());
        // SELF_SELECT 节点发起时的审批人选择随实例快照落库（退回重建同节点任务时仍可复用）
        instance.setApproverSelectionsJson(normalizeSelections(req.getApproverSelections()));
        instance.setInitiatorId(user.getId());
        instance.setInitiatorName(user.getRealName());
        instance.setDeptId(user.getDeptId());
        instance.setDeptName(user.getDeptName());
        instance.setCurrentNodeCode(startNode.getNodeCode());
        instance.setCurrentNodeName(nodeName(startNode));
        instance.setStatus(Integer.valueOf(1));
        instance.setStartTime(now);
        flowInstanceMapper.insert(instance);
        recordService.write(instance.getId(), null, startNode.getNodeCode(), nodeName(startNode), "SUBMIT",
                user.getId(), user.getRealName(), "提交审批", null);
        // 需求 4.7：实例创建成功后立即落「发起人抄送」记录（nodeCode=initiator_cc）。
        // 只写 flow_cc：不生成 flow_task、不参与流转，所以既不会阻塞流程，也不会出现在任何人的待办里。
        ccService.writeInitiatorCc(instance.getId(), ccUserIds);
        // 3-4) 审批人解析 + 首节点任务由引擎推进生成（审批人为空 → 61006 回滚整个事务）
        flowEngine.advance(instance, dsl, startNode.getNodeCode());
        // P1 FR-APV-03：实例创建成功后清理草稿（同一事务；仅本人草稿，不属于自己/不存在则忽略不阻断提交）
        if (draftId != null && draftService.deleteIfOwned(draftId, user.getId())) {
            log.info("[instance] 提交后清理草稿 draftId={} instanceNo={}", draftId, instance.getInstanceNo());
        }
        log.info("[instance] 发起成功 instanceNo={} flow={} initiator={}", instance.getInstanceNo(),
                model.getFlowCode(), user.getUsername());
        return new SubmitResp(instance.getId(), instance.getInstanceNo(), Integer.valueOf(1));
    }

    /**
     * ccUsers 归一 + 校验（需求 4.7「发起人可在提交时手动追加抄送人」）：
     * 1) 不传 / 空数组 / 全是空白串 → 不加抄送，返回空列表（等价「没填」）；
     * 2) 超过 20 个 → 40001；
     * 3) 每个 id 必须是合法数字，且去重后每个 id 都必须指向「启用且未删除」的用户，
     *    否则 40001 并在 msg 里指明是哪个 id（不存在/已删除 与 已停用 分开报）；
     * 4) 允许包含发起人本人：抄送不是审批，不存在自审问题。
     */
    private List<Long> normalizeCcUsers(List<String> ccUsers) {
        List<Long> ids = new ArrayList<Long>();
        if (ccUsers == null || ccUsers.isEmpty()) {
            return ids;
        }
        List<String> raw = new ArrayList<String>();
        for (String value : ccUsers) {
            if (value != null && !value.trim().isEmpty()) {
                raw.add(value.trim());
            }
        }
        if (raw.isEmpty()) {
            return ids;
        }
        if (raw.size() > MAX_CC_USERS) {
            throw invalid("ccUsers 最多 " + MAX_CC_USERS + " 人，实际 " + raw.size() + " 个");
        }
        for (String value : raw) {
            Long id = parseUserId(value);
            if (id == null) {
                throw invalid("ccUsers 中的用户 id 不是合法数字：" + value);
            }
            if (!ids.contains(id)) {
                ids.add(id);
            }
        }
        List<UserRef> enabled = userDirectory.findEnabledUsersByIds(ids);
        Set<Long> enabledIds = new HashSet<Long>();
        if (enabled != null) {
            for (UserRef ref : enabled) {
                if (ref != null && ref.getId() != null) {
                    enabledIds.add(ref.getId());
                }
            }
        }
        for (Long id : ids) {
            if (enabledIds.contains(id)) {
                continue;
            }
            Integer status = userDirectory.userStatus(id);
            if (status == null) {
                throw invalid("ccUsers 中的用户不存在或已删除：" + id);
            }
            if (status.intValue() != 1) {
                throw invalid("ccUsers 中的用户已停用：" + id);
            }
            throw invalid("ccUsers 中的用户不可用：" + id);
        }
        return ids;
    }

    private Long parseUserId(String value) {
        try {
            return Long.valueOf(value.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * approverSelections 归一：{"<nodeCode>":["<userId>",...]} → JSON 字符串。
     * 空 nodeCode / 空 id 列表直接忽略；全部为空时返回 null（等价「未选择」，由 SELF_SELECT 解析抛 61010）。
     */
    private String normalizeSelections(Map<String, List<String>> selections) {
        if (selections == null || selections.isEmpty()) {
            return null;
        }
        Map<String, List<String>> normalized = new LinkedHashMap<String, List<String>>();
        for (Map.Entry<String, List<String>> entry : selections.entrySet()) {
            if (entry.getKey() == null || entry.getKey().trim().isEmpty()) {
                continue;
            }
            List<String> ids = new ArrayList<String>();
            if (entry.getValue() != null) {
                for (String id : entry.getValue()) {
                    if (id != null && !id.trim().isEmpty()) {
                        ids.add(id.trim());
                    }
                }
            }
            if (!ids.isEmpty()) {
                normalized.put(entry.getKey().trim(), ids);
            }
        }
        if (normalized.isEmpty()) {
            return null;
        }
        return JsonUtils.toJson(normalized);
    }

    @Override
    public PageResult<InstanceMineVO> pageMine(InstanceQuery query) {
        CurrentUser user = requireUser();
        InstanceQuery condition = query == null ? new InstanceQuery() : query;
        Page<InstanceMineVO> page = PageUtils.page(condition.getPageNum(), condition.getPageSize());
        long pageNum = page.getCurrent();
        long pageSize = page.getSize();
        List<Integer> statuses = parseStatuses(condition.getStatus());
        String flowCode = isBlank(condition.getFlowCode()) ? null : condition.getFlowCode().trim();
        String keyword = isBlank(condition.getKeyword()) ? null : "%" + condition.getKeyword().trim() + "%";
        // P0-1：投影查询——列表不再加载 form_data_json / form_schema_json 两个大字段；
        // 排序 (start_time DESC, id DESC) 命中 idx_flow_instance_initiator_start。
        // 计数：每次请求只执行 1 次 COUNT（pageNum>1 复用同一份 COUNT，不再对全表重复计数）。
        Long total = flowInstanceMapper.countMine(user.getId(), statuses, flowCode, keyword);
        long totalValue = total == null ? 0L : total.longValue();
        long offset = (pageNum - 1L) * pageSize;
        List<InstanceMineVO> list = new ArrayList<InstanceMineVO>();
        if (totalValue > 0L && offset < totalValue) {
            list = flowInstanceMapper.pageMine(user.getId(), statuses, flowCode, keyword, pageSize, offset);
        }
        return new PageResult<InstanceMineVO>(list, totalValue, pageNum, pageSize);
    }

    @Override
    public InstanceDetailVO detail(Long id) {
        CurrentUser user = requireUser();
        FlowInstance instance = require(id);
        // 需求 9.2：详情访问——参与人（发起人 / 处理人 / 抄送人）校验通过直接放行（优先级高于数据权限）；
        // 否则若数据范围覆盖该实例（所属部门 ∈ deptIds 或发起人是本人；ALL 直接放行）也放行，其余仍是 40300
        if (!isParticipant(instance, user.getId())) {
            DataScope scope = dataScopeService.current();
            if (!scope.canSee(instance.getDeptId(), instance.getInitiatorId(), user.getId())) {
                throw new BizException(ResultCode.FORBIDDEN, "无权查看该审批单：非参与人");
            }
        }
        InstanceDetailVO vo = new InstanceDetailVO();
        vo.setInstance(toVO(instance));
        vo.setFormSchema(instance.getFormSchemaJson());
        vo.setFormData(JsonUtils.parseMap(instance.getFormDataJson()));
        vo.setRecords(recordService.listByInstance(instance.getId()));
        boolean canApprove = false;
        List<CurrentTaskVO> currentTasks = new ArrayList<CurrentTaskVO>();
        for (FlowTask task : flowTaskMapper.selectByInstance(instance.getId())) {
            if (task.getTaskStatus() == null || task.getTaskStatus().intValue() != 0) {
                continue;
            }
            CurrentTaskVO taskVO = new CurrentTaskVO();
            taskVO.setTaskId(task.getId());
            taskVO.setNodeCode(task.getNodeCode());
            taskVO.setNodeName(task.getNodeName());
            taskVO.setAssigneeId(task.getAssigneeId());
            taskVO.setAssigneeName(task.getAssigneeName());
            taskVO.setTaskStatus(task.getTaskStatus());
            taskVO.setCreateTime(task.getCreateTime());
            // 转办 / 后加签产生的任务在这里可以看出来源（NORMAL / TRANSFER / ADD_SIGN，前端可选展示）
            taskVO.setSourceType(TaskSourceType.labelOf(task.getSourceType()));
            // 加签方向（BEFORE/AFTER）一并暴露，前加签等待中的本人任务可从 flow_task 直接看到 sign_type
            taskVO.setSignType(task.getSignType());
            // 委托任务：实际处理人为受托人，原处理人一并暴露（来源 DELEGATE 时详情页可标注「张雷→李娜」）
            taskVO.setOriginalAssigneeId(task.getOriginalAssigneeId());
            taskVO.setOriginalAssigneeName(task.getOriginalAssigneeName());
            currentTasks.add(taskVO);
            if (user.getId().equals(task.getAssigneeId())) {
                canApprove = true;
            }
        }
        vo.setCurrentTasks(currentTasks);
        // V1.1 抄送：详情页展示抄送人与已读状态（前端进入详情后可对未读记录调 /cc/{id}/read）
        vo.setCcUsers(ccService.listByInstance(instance.getId()));
        vo.setCanApprove(Boolean.valueOf(canApprove));
        FlowModel model = flowModelService.getByCode(instance.getFlowCode());
        boolean allowWithdraw = model == null || model.getAllowWithdraw() == null
                || model.getAllowWithdraw().intValue() != 0;
        boolean canWithdraw = user.getId().equals(instance.getInitiatorId())
                && instance.getStatus() != null && instance.getStatus().intValue() == 1
                && allowWithdraw
                && !recordService.hasApproveOrReject(instance.getId());
        vo.setCanWithdraw(Boolean.valueOf(canWithdraw));
        // 催办资格（FR-APV-09）：发起人或管理员（perms 含 *）且实例审批中；是否在限频窗口内不在本字段体现
        boolean admin = user.getPerms() != null && user.getPerms().contains("*");
        boolean canUrge = (user.getId().equals(instance.getInitiatorId()) || admin)
                && instance.getStatus() != null && instance.getStatus().intValue() == 1;
        vo.setCanUrge(Boolean.valueOf(canUrge));
        return vo;
    }

    @Override
    public List<ReturnableNodeVO> returnableNodes(Long id) {
        CurrentUser user = requireUser();
        FlowInstance instance = require(id);
        boolean handler = false;
        for (FlowTask task : flowTaskMapper.selectByInstance(instance.getId())) {
            if (task.getTaskStatus() != null && task.getTaskStatus().intValue() == 0
                    && user.getId().equals(task.getAssigneeId())) {
                handler = true;
                break;
            }
        }
        if (!handler) {
            throw new BizException(ResultCode.FORBIDDEN, "无权查询可退回节点：非当前处理人");
        }
        // 在途实例锁定发起时的 flowVersion：优先取 flow_model_version 快照，取不到回退当前模型
        FlowDsl dsl = flowModelService.getDslForInstance(instance.getFlowCode(), instance.getFlowVersion());
        List<ReturnableNodeVO> list = new ArrayList<ReturnableNodeVO>();
        for (String nodeCode : recordService.completedApprovalNodes(instance.getId())) {
            NodeDef node = dsl.node(nodeCode);
            if (node == null || !"approval".equals(node.getNodeType())) {
                continue;
            }
            if (Boolean.FALSE.equals(node.getAllowReturn())) {
                continue;
            }
            list.add(new ReturnableNodeVO(node.getNodeCode(), nodeName(node)));
        }
        return list;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void withdraw(Long id) {
        CurrentUser user = requireUser();
        FlowInstance instance = require(id);
        if (!user.getId().equals(instance.getInitiatorId())) {
            throw new BizException(ResultCode.FORBIDDEN, "无权限：只有发起人可以撤回");
        }
        if (instance.getStatus() == null || instance.getStatus().intValue() != 1) {
            throw new BizException(ResultCode.FLOW_STATUS_ILLEGAL.getCode(),
                    "流程状态不允许操作：实例当前状态为 " + instance.getStatus());
        }
        if (recordService.hasApproveOrReject(instance.getId())) {
            throw new BizException(ResultCode.FLOW_STATUS_ILLEGAL.getCode(),
                    "流程状态不允许操作：已有审批记录，不能撤回");
        }
        LocalDateTime now = LocalDateTime.now();
        int rows = flowInstanceMapper.close(instance.getId(), Integer.valueOf(4), now,
                FlowEngine.durationSeconds(instance.getStartTime(), now));
        if (rows == 0) {
            throw new BizException(ResultCode.FLOW_STATUS_ILLEGAL.getCode(), "流程状态不允许操作：实例已结束");
        }
        flowTaskMapper.invalidatePendingByInstance(instance.getId());
        recordService.write(instance.getId(), null, instance.getCurrentNodeCode(), instance.getCurrentNodeName(),
                "WITHDRAW", user.getId(), user.getRealName(), "发起人撤回", null);
        // 站内信：审批结果（已撤销）给发起人（best-effort）
        messageService.sendResult(instance, 4);
        log.info("[instance] 撤回 instanceNo={}", instance.getInstanceNo());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void terminate(Long id, String reason) {
        CurrentUser user = requireUser();
        FlowInstance instance = require(id);
        if (instance.getStatus() == null || instance.getStatus().intValue() != 1) {
            throw new BizException(ResultCode.FLOW_STATUS_ILLEGAL.getCode(),
                    "流程状态不允许操作：实例当前状态为 " + instance.getStatus());
        }
        LocalDateTime now = LocalDateTime.now();
        int rows = flowInstanceMapper.close(instance.getId(), Integer.valueOf(5), now,
                FlowEngine.durationSeconds(instance.getStartTime(), now));
        if (rows == 0) {
            throw new BizException(ResultCode.FLOW_STATUS_ILLEGAL.getCode(), "流程状态不允许操作：实例已结束");
        }
        flowTaskMapper.invalidatePendingByInstance(instance.getId());
        recordService.write(instance.getId(), null, instance.getCurrentNodeCode(), instance.getCurrentNodeName(),
                "TERMINATE", user.getId(), user.getRealName(), isBlank(reason) ? "管理员终止" : reason, null);
        // 终止（status=5）属于实例结束，触发开放平台回调（异步、异常吞掉，不影响主流程）
        callbackNotifier.instanceFinished(instance.getId());
        // 站内信：审批结果（已终止）给发起人（best-effort）
        messageService.sendResult(instance, 5);
        log.info("[instance] 终止 instanceNo={}", instance.getInstanceNo());
    }

    /**
     * 催办（P1，FR-APV-09 前半）：
     * 1) 权限：仅发起人本人或管理员（perms 含 *），否则 40300；
     * 2) 实例必须 status=1，否则 40001；
     * 3) 限频：同一实例在 task.urge.interval.minutes（默认 240＝4 小时）内只能催办一次，
     *    以上一条 action=URGE 的 flow_record.created_time 为最近一次催办时间；超限 → 40001 并带剩余分钟数；
     * 4) 动作：给当前所有 task_status=0 的处理人各发一条 URGE 站内信（MessageService.sendUrge，best-effort），
     *    并写一条 action=URGE / opinion=催办 的 flow_record（taskId 为空，nodeCode/nodeName 取实例当前节点），
     *    同一实例多次催办每次各写一条，供轨迹展示与限频判断。
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void urge(Long id) {
        CurrentUser user = requireUser();
        FlowInstance instance = require(id);
        boolean admin = user.getPerms() != null && user.getPerms().contains("*");
        if (!user.getId().equals(instance.getInitiatorId()) && !admin) {
            throw new BizException(ResultCode.FORBIDDEN, "无权催办该审批单：仅发起人或管理员可催办");
        }
        if (instance.getStatus() == null || instance.getStatus().intValue() != 1) {
            throw new BizException(ResultCode.PARAM_INVALID, "流程状态不允许催办：实例当前状态为 " + instance.getStatus());
        }
        int intervalMinutes = sysConfigService.getInt(URGE_INTERVAL_KEY, URGE_INTERVAL_DEFAULT_MINUTES);
        if (intervalMinutes < 0) {
            intervalMinutes = URGE_INTERVAL_DEFAULT_MINUTES;
        }
        LocalDateTime now = LocalDateTime.now();
        if (intervalMinutes > 0) {
            LocalDateTime lastUrgeTime = recordService.latestUrgeTime(instance.getId());
            if (lastUrgeTime != null) {
                LocalDateTime nextAllowed = lastUrgeTime.plusMinutes(intervalMinutes);
                if (now.isBefore(nextAllowed)) {
                    long remainSeconds = Duration.between(now, nextAllowed).getSeconds();
                    long remainMinutes = Math.max(1L, (remainSeconds + 59L) / 60L);
                    throw new BizException(ResultCode.PARAM_INVALID.getCode(),
                            "催办过于频繁，请稍后再试（剩余 " + remainMinutes + " 分钟）");
                }
            }
        }
        int urged = 0;
        for (FlowTask task : flowTaskMapper.selectByInstance(instance.getId())) {
            if (task.getTaskStatus() == null || task.getTaskStatus().intValue() != 0) {
                continue;
            }
            String nodeName = isBlank(task.getNodeName()) ? task.getNodeCode() : task.getNodeName();
            messageService.sendUrge(instance, nodeName, task.getAssigneeId());
            urged++;
        }
        recordService.write(instance.getId(), null, instance.getCurrentNodeCode(), instance.getCurrentNodeName(),
                "URGE", user.getId(), user.getRealName(), "催办", null);
        log.info("[instance] 催办 instanceNo={} operator={} urgedTasks={}", instance.getInstanceNo(),
                user.getUsername(), urged);
    }

    /**
     * 是否为该实例的参与人（发起人 / 处理人 / 抄送人）。参与人可见性优先级高于数据权限。
     */
    private boolean isParticipant(FlowInstance instance, Long userId) {
        if (userId == null) {
            throw new BizException(ResultCode.UNAUTHORIZED);
        }
        if (userId.equals(instance.getInitiatorId())) {
            return true;
        }
        if (flowTaskMapper.countByInstanceAndAssignee(instance.getId(), userId) > 0) {
            return true;
        }
        if (recordService.countByOperator(instance.getId(), userId) > 0) {
            return true;
        }
        // V1.1：抄送人也是参与人，可以查看该实例详情
        return ccService.countByInstanceAndUser(instance.getId(), userId) > 0;
    }

    @Override
    public PageResult<InstanceAdminVO> pageAll(InstanceAdminQuery query) {
        CurrentUser user = requireUser();
        InstanceAdminQuery condition = query == null ? new InstanceAdminQuery() : query;
        Page<FlowInstance> page = PageUtils.page(condition.getPageNum(), condition.getPageSize());
        QueryWrapper<FlowInstance> wrapper = adminWrapper(condition, user);
        wrapper.orderByDesc("start_time", "id");
        IPage<FlowInstance> result = flowInstanceMapper.selectPage(page, wrapper);
        List<InstanceAdminVO> list = new ArrayList<InstanceAdminVO>();
        for (FlowInstance row : result.getRecords()) {
            list.add(toAdminVO(row));
        }
        return new PageResult<InstanceAdminVO>(list, result.getTotal(), result.getCurrent(), result.getSize());
    }

    @Override
    public String exportCsv(InstanceAdminQuery query) {
        CurrentUser user = requireUser();
        InstanceAdminQuery condition = query == null ? new InstanceAdminQuery() : query;
        QueryWrapper<FlowInstance> wrapper = adminWrapper(condition, user);
        wrapper.orderByDesc("start_time", "id");
        wrapper.last("LIMIT " + MAX_EXPORT_ROWS);
        List<FlowInstance> rows = flowInstanceMapper.selectList(wrapper);
        StringBuilder sb = new StringBuilder(2048 + rows.size() * 160);
        sb.append('\uFEFF');
        sb.append("单号,标题,流程,发起人,部门,状态,当前节点,发起时间,结束时间,耗时秒\r\n");
        for (FlowInstance row : rows) {
            sb.append(csv(row.getInstanceNo())).append(',')
                    .append(csv(row.getTitle())).append(',')
                    .append(csv(row.getFlowName())).append(',')
                    .append(csv(row.getInitiatorName())).append(',')
                    .append(csv(row.getDeptName())).append(',')
                    .append(csv(statusLabel(row.getStatus()))).append(',')
                    .append(csv(row.getCurrentNodeName())).append(',')
                    .append(csv(DateTimeUtils.format(row.getStartTime()))).append(',')
                    .append(csv(DateTimeUtils.format(row.getEndTime()))).append(',')
                    .append(csv(row.getDurationSeconds())).append("\r\n");
        }
        return sb.toString();
    }

    /**
     * 全量审批查询 / 导出的公共条件（P1 FR-RPT-02）：筛选条件 + 数据权限。
     * 数据权限：非 ALL 时只返回 dept_id ∈ 数据范围 或 发起人=当前用户 的实例；管理员（*）不受限。
     * 只 select 列表所需列，不加载 form_data_json / form_schema_json 快照大字段。
     */
    private QueryWrapper<FlowInstance> adminWrapper(InstanceAdminQuery condition, CurrentUser user) {
        QueryWrapper<FlowInstance> wrapper = new QueryWrapper<FlowInstance>();
        wrapper.select("id", "instance_no", "title", "flow_code", "flow_name", "initiator_id",
                "initiator_name", "dept_id", "dept_name", "status", "current_node_code", "current_node_name",
                "start_time", "end_time", "duration_seconds");
        if (!isBlank(condition.getKeyword())) {
            String keyword = condition.getKeyword().trim();
            wrapper.and(w -> w.like("title", keyword).or().like("instance_no", keyword));
        }
        if (!isBlank(condition.getFlowCode())) {
            wrapper.eq("flow_code", condition.getFlowCode().trim());
        }
        if (!isBlank(condition.getStatus())) {
            Integer status = parseStatus(condition.getStatus());
            wrapper.eq("status", status);
        }
        if (!isBlank(condition.getDeptId())) {
            Long deptId = parseLong(condition.getDeptId().trim(), "deptId");
            wrapper.eq("dept_id", deptId);
        }
        LocalDateTime start = DateTimeUtils.parseFlexible(condition.getStartTime(), "startTime");
        if (start != null) {
            wrapper.ge("start_time", start);
        }
        String endRaw = condition.getEndTime() == null ? null : condition.getEndTime().trim();
        if (endRaw != null && !endRaw.isEmpty()) {
            LocalDateTime end = DateTimeUtils.parseFlexible(endRaw, "endTime");
            if (endRaw.length() <= 10) {
                // 仅日期：end 取当日 23:59:59（按 < 次日 00:00:00 实现，含当日全部时刻）
                wrapper.lt("start_time", end.plusDays(1));
            } else {
                wrapper.le("start_time", end);
            }
        }
        // 数据权限（需求 9.2）：复用 DataScopeService；管理员（perms 含 *）/任一启用角色 scope=1 → ALL 不受限
        DataScope scope = dataScopeService.current();
        if (!scope.isAll()) {
            Long currentUserId = user.getId();
            if (!scope.deptIds().isEmpty()) {
                wrapper.and(w -> w.in("dept_id", scope.deptIds()).or().eq("initiator_id", currentUserId));
            } else {
                wrapper.eq("initiator_id", currentUserId);
            }
        }
        return wrapper;
    }

    private InstanceAdminVO toAdminVO(FlowInstance instance) {
        InstanceAdminVO vo = new InstanceAdminVO();
        vo.setId(instance.getId());
        vo.setInstanceNo(instance.getInstanceNo());
        vo.setTitle(instance.getTitle());
        vo.setFlowCode(instance.getFlowCode());
        vo.setFlowName(instance.getFlowName());
        vo.setInitiatorId(instance.getInitiatorId());
        vo.setInitiatorName(instance.getInitiatorName());
        vo.setDeptId(instance.getDeptId());
        vo.setDeptName(instance.getDeptName());
        vo.setStatus(instance.getStatus());
        vo.setCurrentNodeCode(instance.getCurrentNodeCode());
        vo.setCurrentNodeName(instance.getCurrentNodeName());
        vo.setStartTime(instance.getStartTime());
        vo.setEndTime(instance.getEndTime());
        vo.setDurationSeconds(instance.getDurationSeconds());
        return vo;
    }

    /** 状态中文标签（CSV 导出用）：1 审批中 2 已通过 3 已拒绝 4 已撤销 5 已终止，其余为空串。 */
    private String statusLabel(Integer status) {
        if (status == null) {
            return "";
        }
        switch (status.intValue()) {
            case 1:
                return "审批中";
            case 2:
                return "已通过";
            case 3:
                return "已拒绝";
            case 4:
                return "已撤销";
            case 5:
                return "已终止";
            default:
                return "";
        }
    }

    /** CSV 字段转义：含逗号、双引号、换行时整体用双引号包裹，内部双引号翻倍。 */
    private String csv(Object value) {
        if (value == null) {
            return "";
        }
        String text = String.valueOf(value);
        boolean needQuote = text.indexOf(',') >= 0 || text.indexOf('"') >= 0
                || text.indexOf('\n') >= 0 || text.indexOf('\r') >= 0;
        if (!needQuote) {
            return text;
        }
        return "\"" + text.replace("\"", "\"\"") + "\"";
    }

    /** 导出筛选状态：精确单个整数（1-5），非数字 → 40001。 */
    private Integer parseStatus(String value) {
        try {
            return Integer.valueOf(value.trim());
        } catch (NumberFormatException e) {
            throw invalid("状态参数格式错误：" + value);
        }
    }

    private Long parseLong(String value, String label) {
        try {
            return Long.valueOf(value);
        } catch (NumberFormatException e) {
            throw invalid(label + " 不是合法数字：" + value);
        }
    }

    /** 可选的草稿 id：空/空白 → null；非数字 → 40001。 */
    private Long parseDraftId(String value) {
        if (isBlank(value)) {
            return null;
        }
        return parseLong(value.trim(), "draftId");
    }

    private FlowInstance require(Long id) {
        FlowInstance instance = id == null ? null : flowInstanceMapper.selectById(id);
        if (instance == null) {
            throw new BizException(ResultCode.NOT_FOUND, "审批单不存在或已被删除");
        }
        return instance;
    }

    private CurrentUser requireUser() {
        CurrentUser user = UserContext.get();
        if (user == null || user.getId() == null) {
            throw new BizException(ResultCode.UNAUTHORIZED);
        }
        return user;
    }

    private InstanceVO toVO(FlowInstance instance) {
        InstanceVO vo = new InstanceVO();
        vo.setId(instance.getId());
        vo.setInstanceNo(instance.getInstanceNo());
        vo.setTitle(instance.getTitle());
        vo.setFlowCode(instance.getFlowCode());
        vo.setFlowName(instance.getFlowName());
        vo.setFlowVersion(instance.getFlowVersion());
        vo.setFormCode(instance.getFormCode());
        vo.setFormVersion(instance.getFormVersion());
        vo.setStatus(instance.getStatus());
        vo.setInitiatorId(instance.getInitiatorId());
        vo.setInitiatorName(instance.getInitiatorName());
        vo.setDeptId(instance.getDeptId());
        vo.setDeptName(instance.getDeptName());
        vo.setCurrentNodeCode(instance.getCurrentNodeCode());
        vo.setCurrentNodeName(instance.getCurrentNodeName());
        vo.setStartTime(instance.getStartTime());
        vo.setEndTime(instance.getEndTime());
        vo.setDurationSeconds(instance.getDurationSeconds());
        return vo;
    }

    private List<Integer> parseStatuses(String status) {
        List<Integer> list = new ArrayList<Integer>();
        if (isBlank(status)) {
            return list;
        }
        String[] parts = status.split(",");
        for (String part : parts) {
            if (part == null || part.trim().isEmpty()) {
                continue;
            }
            try {
                list.add(Integer.valueOf(part.trim()));
            } catch (NumberFormatException e) {
                throw invalid("状态参数格式错误：" + part);
            }
        }
        return list;
    }

    private String nodeName(NodeDef node) {
        return node.getNodeName() == null || node.getNodeName().trim().isEmpty()
                ? node.getNodeCode() : node.getNodeName().trim();
    }

    private boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }

    private BizException invalid(String detail) {
        return new BizException(ResultCode.PARAM_INVALID.getCode(), "参数校验失败：" + detail);
    }
}
