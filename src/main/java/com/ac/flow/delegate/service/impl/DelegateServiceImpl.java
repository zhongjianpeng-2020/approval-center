package com.ac.flow.delegate.service.impl;

import com.ac.common.directory.UserDirectory;
import com.ac.common.directory.UserRef;
import com.ac.common.security.CurrentUser;
import com.ac.common.security.UserContext;
import com.ac.common.util.DateTimeUtils;
import com.ac.common.web.BizException;
import com.ac.common.web.ResultCode;
import com.ac.flow.delegate.DelegateTarget;
import com.ac.flow.delegate.dto.DelegateCreateReq;
import com.ac.flow.delegate.dto.DelegateVO;
import com.ac.flow.delegate.entity.FlowDelegate;
import com.ac.flow.delegate.mapper.FlowDelegateMapper;
import com.ac.flow.delegate.service.DelegateService;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 委托实现（需求 4.6.4）。V1 只做「派单重定向」这一种简化模型：
 * 委托期间任务直接派给受托人，原处理人不持有该任务；到期后新任务不再委托，已生成任务保持不动。
 */
@Service
public class DelegateServiceImpl implements DelegateService {

    private static final Logger log = LoggerFactory.getLogger(DelegateServiceImpl.class);
    private static final int STATUS_ACTIVE = 1;
    private static final int MAX_SCOPE = 500;
    private static final int MAX_REMARK = 255;

    private final FlowDelegateMapper flowDelegateMapper;
    private final UserDirectory userDirectory;

    public DelegateServiceImpl(FlowDelegateMapper flowDelegateMapper, UserDirectory userDirectory) {
        this.flowDelegateMapper = flowDelegateMapper;
        this.userDirectory = userDirectory;
    }

    @Override
    public List<DelegateVO> listMine() {
        CurrentUser user = requireUser();
        QueryWrapper<FlowDelegate> wrapper = new QueryWrapper<FlowDelegate>();
        wrapper.eq("delegator_id", user.getId());
        wrapper.orderByDesc("id");
        List<FlowDelegate> rows = flowDelegateMapper.selectList(wrapper);
        return toVOList(rows);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public DelegateVO create(DelegateCreateReq req) {
        CurrentUser user = requireUser();
        if (req == null || req.getDelegateId() == null) {
            throw invalid("被委托人不能为空");
        }
        Long delegateId = req.getDelegateId();
        if (delegateId.equals(user.getId())) {
            throw invalid("不能委托给自己");
        }
        // 被委托人必须存在且启用：按需求统一 40001（不区分 40400/40102）
        if (!userDirectory.existsUser(delegateId)) {
            throw invalid("被委托人必须存在且启用：" + delegateId);
        }
        LocalDateTime startTime = DateTimeUtils.parseFlexible(req.getStartTime(), "开始时间");
        LocalDateTime endTime = DateTimeUtils.parseFlexible(req.getEndTime(), "结束时间");
        if (startTime == null) {
            throw invalid("开始时间不能为空");
        }
        if (endTime == null) {
            throw invalid("结束时间不能为空");
        }
        if (!endTime.isAfter(startTime)) {
            throw invalid("结束时间必须晚于开始时间");
        }
        String flowScope = normalizeScope(req.getFlowScope());
        String remark = normalizeRemark(req.getRemark());
        List<UserRef> delegates = userDirectory.findEnabledUsersByIds(Collections.singletonList(delegateId));
        if (delegates.isEmpty()) {
            throw invalid("被委托人必须存在且启用：" + delegateId);
        }
        FlowDelegate entity = new FlowDelegate();
        entity.setDelegatorId(user.getId());
        entity.setDelegatorName(user.getRealName() == null ? user.getUsername() : user.getRealName());
        entity.setDelegateId(delegateId);
        entity.setDelegateName(delegates.get(0).getRealName());
        entity.setFlowScope(flowScope);
        entity.setStartTime(startTime);
        entity.setEndTime(endTime);
        entity.setStatus(Integer.valueOf(STATUS_ACTIVE));
        entity.setRemark(remark);
        flowDelegateMapper.insert(entity);
        log.info("[delegate] 新建委托 delegator={}({}) -> delegate={}({}) scope={} {} ~ {}",
                user.getId(), user.getRealName(), delegateId, delegates.get(0).getRealName(),
                flowScope == null ? "全部流程" : flowScope, DateTimeUtils.format(startTime),
                DateTimeUtils.format(endTime));
        return toVO(entity);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void delete(Long id) {
        CurrentUser user = requireUser();
        FlowDelegate entity = id == null ? null : flowDelegateMapper.selectById(id);
        if (entity == null) {
            throw new BizException(ResultCode.NOT_FOUND, "委托不存在或已被删除");
        }
        if (!user.getId().equals(entity.getDelegatorId())) {
            throw new BizException(ResultCode.FORBIDDEN, "无权限：只能删除自己的委托");
        }
        flowDelegateMapper.deleteById(id);
        log.info("[delegate] 删除委托 id={} delegator={}", id, user.getId());
    }

    @Override
    public List<DelegateVO> listActiveAsDelegate() {
        CurrentUser user = requireUser();
        LocalDateTime now = LocalDateTime.now();
        QueryWrapper<FlowDelegate> wrapper = new QueryWrapper<FlowDelegate>();
        wrapper.eq("delegate_id", user.getId());
        wrapper.eq("status", STATUS_ACTIVE);
        wrapper.le("start_time", now);
        wrapper.ge("end_time", now);
        wrapper.orderByDesc("id");
        return toVOList(flowDelegateMapper.selectList(wrapper));
    }

    @Override
    public DelegateTarget applyDelegate(UserRef user, String flowCode, LocalDateTime at) {
        if (user == null || user.getId() == null || at == null) {
            return null;
        }
        QueryWrapper<FlowDelegate> wrapper = new QueryWrapper<FlowDelegate>();
        wrapper.eq("delegator_id", user.getId());
        wrapper.eq("status", STATUS_ACTIVE);
        wrapper.le("start_time", at);
        wrapper.ge("end_time", at);
        wrapper.orderByDesc("id");
        List<FlowDelegate> rows = flowDelegateMapper.selectList(wrapper);
        for (FlowDelegate row : rows) {
            if (!scopeMatches(row.getFlowScope(), flowCode)) {
                continue;
            }
            List<UserRef> delegates = userDirectory.findEnabledUsersByIds(
                    Collections.singletonList(row.getDelegateId()));
            if (delegates.isEmpty()) {
                log.warn("[delegate] 受托人已停用或不存在，委托不生效 delegateId={}", row.getDelegateId());
                continue;
            }
            log.info("[delegate] 命中委托：原处理人 {}({}) 任务派给受托人 {}({}) flow={}",
                    user.getId(), user.getRealName(), delegates.get(0).getId(),
                    delegates.get(0).getRealName(), flowCode);
            return new DelegateTarget(delegates.get(0), user);
        }
        return null;
    }

    /** 流程范围匹配：空 = 全部流程；否则逗号分隔 flowCode 精确匹配（忽略大小写）。 */
    private boolean scopeMatches(String flowScope, String flowCode) {
        if (flowScope == null || flowScope.trim().isEmpty()) {
            return true;
        }
        if (flowCode == null) {
            return false;
        }
        for (String item : flowScope.split(",")) {
            if (!item.trim().isEmpty() && item.trim().equalsIgnoreCase(flowCode)) {
                return true;
            }
        }
        return false;
    }

    private String normalizeScope(String flowScope) {
        if (flowScope == null || flowScope.trim().isEmpty()) {
            return null;
        }
        String value = flowScope.trim();
        if (value.length() > MAX_SCOPE) {
            throw invalid("流程范围不能超过 " + MAX_SCOPE + " 字");
        }
        return value;
    }

    private String normalizeRemark(String remark) {
        if (remark == null || remark.trim().isEmpty()) {
            return null;
        }
        String value = remark.trim();
        if (value.length() > MAX_REMARK) {
            throw invalid("备注不能超过 " + MAX_REMARK + " 字");
        }
        return value;
    }

    private List<DelegateVO> toVOList(List<FlowDelegate> rows) {
        List<DelegateVO> list = new ArrayList<DelegateVO>();
        for (FlowDelegate row : rows) {
            list.add(toVO(row));
        }
        return list;
    }

    private DelegateVO toVO(FlowDelegate entity) {
        DelegateVO vo = new DelegateVO();
        vo.setId(entity.getId());
        vo.setDelegatorId(entity.getDelegatorId());
        vo.setDelegatorName(entity.getDelegatorName());
        vo.setDelegateId(entity.getDelegateId());
        vo.setDelegateName(entity.getDelegateName());
        vo.setFlowScope(entity.getFlowScope());
        vo.setStartTime(entity.getStartTime());
        vo.setEndTime(entity.getEndTime());
        vo.setStatus(entity.getStatus());
        vo.setRemark(entity.getRemark());
        return vo;
    }

    private CurrentUser requireUser() {
        CurrentUser user = UserContext.get();
        if (user == null || user.getId() == null) {
            throw new BizException(ResultCode.UNAUTHORIZED);
        }
        return user;
    }

    private BizException invalid(String detail) {
        return new BizException(ResultCode.PARAM_INVALID.getCode(), "参数校验失败：" + detail);
    }
}
