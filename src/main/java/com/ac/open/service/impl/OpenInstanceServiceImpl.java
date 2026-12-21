package com.ac.open.service.impl;

import com.ac.common.config.SysConfigService;
import com.ac.common.security.CurrentUser;
import com.ac.common.security.LoginUserService;
import com.ac.common.security.UserContext;
import com.ac.common.web.BizException;
import com.ac.common.web.ResultCode;
import com.ac.flow.instance.dto.SubmitReq;
import com.ac.flow.instance.dto.SubmitResp;
import com.ac.flow.instance.entity.FlowInstance;
import com.ac.flow.instance.service.InstanceService;
import com.ac.flow.task.entity.FlowTask;
import com.ac.open.callback.OpenCallbackNotifier;
import com.ac.open.dto.OpenAssigneeVO;
import com.ac.open.dto.OpenInstanceCreateReq;
import com.ac.open.dto.OpenInstanceCreateResp;
import com.ac.open.dto.OpenInstanceDetailVO;
import com.ac.open.entity.OpenApp;
import com.ac.open.entity.OpenInstance;
import com.ac.open.mapper.OpenInstanceMapper;
import com.ac.open.security.OpenAppContext;
import com.ac.open.service.OpenInstanceService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 开放接口实例服务实现。
 *
 * <p>幂等设计：open_instance (app_key, idempotency_key) 唯一约束 + 「先占位再提交」：
 * 1) 已有映射且 instance_id 非空 → 直接返回首次结果；
 * 2) 无映射 → 插入占位行（instance_id 为空），唯一键保证并发只有一个请求能占位；
 * 3) 占位成功后调用站内 InstanceService.submit 创建实例，再把 instance_id / instance_no 回填；
 * 4) 提交失败物理删除占位，允许第三方用同一 key 重试；占位超过 60 秒无结果视为中断，删除重来。</p>
 *
 * <p>发起人解析优先级：
 * 1) 请求体 initiatorId（纯数字用户ID）非空 → 用该用户；
 * 2) 否则 initiatorUsername（登录账号）非空 → 用该用户；
 * 3) 都为空 → 保持原逻辑：读 app.open.initiator-user-id（application.yml 默认 1001=admin），
 *    可用 sys_config 键 open.app.&lt;appKey&gt;.user-id 按应用覆盖。
 * 两个字段都传时必须指向同一用户，否则 40001；显式指定的用户不存在/已删除/已停用 → 40001。
 * 幂等命中时直接返回首次结果，不校验本次传入的发起人字段。</p>
 */
@Service
public class OpenInstanceServiceImpl implements OpenInstanceService {

    private static final Logger log = LoggerFactory.getLogger(OpenInstanceServiceImpl.class);

    private static final int MAX_IDEMPOTENCY_KEY_LENGTH = 128;
    private static final int MAX_TITLE_LENGTH = 200;
    private static final int WAIT_LOOP = 10;
    private static final long WAIT_INTERVAL_MS = 200L;
    private static final long STALE_RESERVATION_SECONDS = 60L;

    private final OpenInstanceMapper openInstanceMapper;
    private final InstanceService instanceService;
    private final LoginUserService loginUserService;
    private final SysConfigService sysConfigService;
    private final OpenCallbackNotifier callbackNotifier;
    private final long defaultInitiatorUserId;

    public OpenInstanceServiceImpl(OpenInstanceMapper openInstanceMapper, InstanceService instanceService,
                                   LoginUserService loginUserService, SysConfigService sysConfigService,
                                   OpenCallbackNotifier callbackNotifier,
                                   @Value("${app.open.initiator-user-id:1001}") long defaultInitiatorUserId) {
        this.openInstanceMapper = openInstanceMapper;
        this.instanceService = instanceService;
        this.loginUserService = loginUserService;
        this.sysConfigService = sysConfigService;
        this.callbackNotifier = callbackNotifier;
        this.defaultInitiatorUserId = defaultInitiatorUserId;
    }

    @Override
    public OpenInstanceCreateResp create(OpenInstanceCreateReq req) {
        OpenApp app = requireApp();
        validate(req);
        String appKey = app.getAppKey();
        String idempotencyKey = req.getIdempotencyKey().trim();

        OpenInstance existing = openInstanceMapper.selectByAppKeyAndKey(appKey, idempotencyKey);
        if (existing != null) {
            OpenInstanceCreateResp hit = reuse(existing);
            if (hit != null) {
                return hit;
            }
        }
        // 幂等命中直接返回首次结果，不校验本次传入的发起人字段；真正创建前先完成发起人参数格式校验
        //（用户是否存在/是否冲突在 submitAndLink 解析时校验，失败由 catch 物理删除占位）
        validateInitiatorFormat(req);
        OpenInstance reservation = new OpenInstance();
        reservation.setAppKey(appKey);
        reservation.setIdempotencyKey(idempotencyKey);
        try {
            openInstanceMapper.insert(reservation);
        } catch (DuplicateKeyException e) {
            OpenInstance concurrent = openInstanceMapper.selectByAppKeyAndKey(appKey, idempotencyKey);
            OpenInstanceCreateResp hit = concurrent == null ? null : reuse(concurrent);
            if (hit != null) {
                return hit;
            }
            throw new BizException(ResultCode.CONFLICT.getCode(),
                    "同一 idempotencyKey 的首次请求仍在处理中，请稍后重试：" + idempotencyKey);
        }
        return submitAndLink(app, req, reservation);
    }

    @Override
    public OpenInstanceDetailVO detail(String instanceNo) {
        OpenApp app = requireApp();
        if (isBlank(instanceNo)) {
            throw invalid("instanceNo 不能为空");
        }
        OpenInstance relation = openInstanceMapper.selectByAppKeyAndInstanceNo(app.getAppKey(), instanceNo.trim());
        if (relation == null || relation.getInstanceId() == null) {
            throw new BizException(ResultCode.NOT_FOUND.getCode(), "审批单不存在或不属于该应用：" + instanceNo);
        }
        FlowInstance instance = openInstanceMapper.selectFlowInstanceById(relation.getInstanceId());
        if (instance == null) {
            throw new BizException(ResultCode.NOT_FOUND.getCode(), "审批单不存在或已被删除：" + instanceNo);
        }
        OpenInstanceDetailVO vo = new OpenInstanceDetailVO();
        vo.setInstanceNo(instance.getInstanceNo());
        vo.setTitle(instance.getTitle());
        vo.setFlowName(instance.getFlowName());
        vo.setStatus(instance.getStatus());
        vo.setCurrentNodeName(instance.getCurrentNodeName());
        vo.setInitiatorName(instance.getInitiatorName());
        vo.setStartTime(instance.getStartTime());
        vo.setEndTime(instance.getEndTime());
        List<OpenAssigneeVO> assignees = new ArrayList<OpenAssigneeVO>();
        for (FlowTask task : openInstanceMapper.selectPendingTasks(instance.getId())) {
            assignees.add(new OpenAssigneeVO(task.getAssigneeId(), task.getAssigneeName()));
        }
        vo.setCurrentAssignees(assignees);
        return vo;
    }

    /**
     * 复用已有幂等记录：返回首次结果；占位已超过 60 秒仍无实例时物理删除并返回 null（调用方重新占位）。
     */
    private OpenInstanceCreateResp reuse(OpenInstance relation) {
        OpenInstance current = relation;
        for (int i = 0; i < WAIT_LOOP; i++) {
            if (current.getInstanceId() != null) {
                FlowInstance instance = openInstanceMapper.selectFlowInstanceById(current.getInstanceId());
                if (instance == null) {
                    throw new BizException(ResultCode.NOT_FOUND.getCode(),
                            "幂等记录对应的审批单不存在：" + current.getInstanceNo());
                }
                log.info("[open] 幂等命中 idempotencyKey={} instanceNo={}", current.getIdempotencyKey(),
                        instance.getInstanceNo());
                return toResp(instance);
            }
            sleepQuietly();
            current = openInstanceMapper.selectByAppKeyAndKey(current.getAppKey(), current.getIdempotencyKey());
            if (current == null) {
                return null;
            }
        }
        if (current.getInstanceId() != null) {
            FlowInstance instance = openInstanceMapper.selectFlowInstanceById(current.getInstanceId());
            if (instance != null) {
                return toResp(instance);
            }
        }
        if (current.getCreatedTime() != null
                && current.getCreatedTime().isBefore(LocalDateTime.now().minusSeconds(STALE_RESERVATION_SECONDS))) {
            openInstanceMapper.physicalDelete(current.getId());
            log.warn("[open] 幂等占位超过 {} 秒仍无实例，已清理并允许重试 idempotencyKey={}",
                    STALE_RESERVATION_SECONDS, current.getIdempotencyKey());
            return null;
        }
        throw new BizException(ResultCode.CONFLICT.getCode(),
                "同一 idempotencyKey 的首次请求仍在处理中，请稍后重试：" + current.getIdempotencyKey());
    }

    private OpenInstanceCreateResp submitAndLink(OpenApp app, OpenInstanceCreateReq req, OpenInstance reservation) {
        try {
            CurrentUser initiator = resolveInitiator(app.getAppKey(), req);
            UserContext.set(initiator);
            SubmitReq submitReq = new SubmitReq();
            submitReq.setFlowCode(req.getFlowCode().trim());
            submitReq.setTitle(req.getTitle() == null ? null : req.getTitle().trim());
            submitReq.setFormData(req.getFormData());
            SubmitResp result = instanceService.submit(submitReq, null);
            reservation.setInstanceId(result.getInstanceId());
            reservation.setInstanceNo(result.getInstanceNo());
            openInstanceMapper.updateById(reservation);
            // 极短流程可能在 submit 事务内就已结束，此时 open_instance 尚未落库、引擎侧回调会被跳过；
            // 这里补一次结束事件判定（notifier 按实例单号去重，重复触发安全）
            callbackNotifier.instanceFinished(result.getInstanceId());
            log.info("[open] 发起成功 appKey={} flowCode={} instanceNo={} idempotencyKey={} initiatorId={}",
                    app.getAppKey(), req.getFlowCode(), result.getInstanceNo(), reservation.getIdempotencyKey(),
                    initiator.getId());
            return toResp(result);
        } catch (RuntimeException e) {
            // 创建失败：物理删除占位，允许第三方用同一 idempotencyKey 重试
            openInstanceMapper.physicalDelete(reservation.getId());
            throw e;
        } finally {
            UserContext.clear();
        }
    }

    /**
     * 解析本次发起的发起人：initiatorId 非空优先；否则 initiatorUsername；都为空走应用默认发起人。
     * 显式指定的用户不存在/已删除/已停用 → 40001（调用方参数错误，不沿用默认发起人的 40102）。
     */
    private CurrentUser resolveInitiator(String appKey, OpenInstanceCreateReq req) {
        String rawId = req.getInitiatorId();
        String rawUsername = req.getInitiatorUsername();
        boolean hasId = !isBlank(rawId);
        boolean hasUsername = !isBlank(rawUsername);
        if (!hasId && !hasUsername) {
            return resolveDefaultInitiator(appKey);
        }
        CurrentUser byId = null;
        if (hasId) {
            Long userId = parseInitiatorId(rawId);
            byId = userId == null ? null : loginUserService.loadByUserId(userId);
            if (byId == null) {
                throw invalid("发起人不存在或已停用：" + rawId.trim());
            }
        }
        CurrentUser byUsername = null;
        if (hasUsername) {
            byUsername = loginUserService.loadByUsername(rawUsername.trim());
            if (byUsername == null) {
                throw invalid("发起人不存在或已停用：" + rawUsername.trim());
            }
        }
        if (byId != null && byUsername != null && !byId.getId().equals(byUsername.getId())) {
            throw invalid("initiatorId 与 initiatorUsername 指向不同用户");
        }
        return byId != null ? byId : byUsername;
    }

    /**
     * 发起人参数格式校验（纯数字用户ID）；在占用幂等键之前调用，格式错误不占位。
     */
    private void validateInitiatorFormat(OpenInstanceCreateReq req) {
        String rawId = req.getInitiatorId();
        if (!isBlank(rawId) && !rawId.trim().matches("\\d+")) {
            throw invalid("initiatorId 必须为数字用户ID");
        }
    }

    /** 纯数字用户ID → Long；非纯数字抛 40001，纯数字但超出 BIGINT 范围返回 null（按用户不存在处理）。 */
    private Long parseInitiatorId(String rawId) {
        String trimmed = rawId.trim();
        if (!trimmed.matches("\\d+")) {
            throw invalid("initiatorId 必须为数字用户ID");
        }
        try {
            return Long.valueOf(trimmed);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** 都未传 initiatorId / initiatorUsername 时的原有逻辑：应用默认发起人。 */
    private CurrentUser resolveDefaultInitiator(String appKey) {
        long userId = defaultInitiatorUserId;
        String override = sysConfigService.get("open.app." + appKey + ".user-id", null);
        if (override != null && !override.trim().isEmpty()) {
            try {
                userId = Long.parseLong(override.trim());
            } catch (NumberFormatException e) {
                throw invalid("sys_config open.app." + appKey + ".user-id 不是合法用户ID");
            }
        }
        CurrentUser user = loginUserService.loadByUserId(Long.valueOf(userId));
        if (user == null) {
            throw new BizException(ResultCode.ACCOUNT_DISABLED.getCode(),
                    "开放接口绑定的发起人不存在或已停用：" + userId);
        }
        return user;
    }

    private void validate(OpenInstanceCreateReq req) {
        if (req == null) {
            throw invalid("请求体不能为空");
        }
        if (isBlank(req.getFlowCode())) {
            throw invalid("flowCode 不能为空");
        }
        if (isBlank(req.getIdempotencyKey())) {
            throw invalid("idempotencyKey 不能为空（开放接口必须幂等）");
        }
        if (req.getIdempotencyKey().trim().length() > MAX_IDEMPOTENCY_KEY_LENGTH) {
            throw invalid("idempotencyKey 长度不能超过 " + MAX_IDEMPOTENCY_KEY_LENGTH);
        }
        if (req.getTitle() != null && req.getTitle().trim().length() > MAX_TITLE_LENGTH) {
            throw invalid("title 长度不能超过 " + MAX_TITLE_LENGTH);
        }
    }

    private OpenApp requireApp() {
        OpenApp app = OpenAppContext.get();
        if (app == null) {
            throw new BizException(ResultCode.UNAUTHORIZED);
        }
        return app;
    }

    private OpenInstanceCreateResp toResp(FlowInstance instance) {
        return new OpenInstanceCreateResp(instance.getId(), instance.getInstanceNo(), instance.getStatus());
    }

    private OpenInstanceCreateResp toResp(SubmitResp result) {
        return new OpenInstanceCreateResp(result.getInstanceId(), result.getInstanceNo(), result.getStatus());
    }

    private void sleepQuietly() {
        try {
            Thread.sleep(WAIT_INTERVAL_MS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }

    private BizException invalid(String detail) {
        return new BizException(ResultCode.PARAM_INVALID.getCode(), "参数校验失败：" + detail);
    }
}
