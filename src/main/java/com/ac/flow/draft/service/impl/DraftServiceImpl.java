package com.ac.flow.draft.service.impl;

import com.ac.common.security.CurrentUser;
import com.ac.common.security.UserContext;
import com.ac.common.util.JsonUtils;
import com.ac.common.util.PageUtils;
import com.ac.common.web.BizException;
import com.ac.common.web.PageResult;
import com.ac.common.web.ResultCode;
import com.ac.flow.draft.dto.DraftListVO;
import com.ac.flow.draft.dto.DraftQuery;
import com.ac.flow.draft.dto.DraftSaveReq;
import com.ac.flow.draft.dto.DraftVO;
import com.ac.flow.draft.entity.FlowDraft;
import com.ac.flow.draft.mapper.FlowDraftMapper;
import com.ac.flow.draft.service.DraftService;
import com.ac.flow.model.entity.FlowModel;
import com.ac.flow.model.service.FlowModelService;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 草稿服务实现（P1 FR-APV-03）。
 *
 * <p>约定：</p>
 * <ul>
 *   <li>所有接口登录即可，只能操作自己的草稿；别人的草稿 40300，不存在 40400；</li>
 *   <li>flowCode 必填且必须是已发布流程，否则 61001；flowName / formCode 保存时从 flow_model 取；</li>
 *   <li>title 为空默认「未命名草稿」，超过 200 字符 40001；</li>
 *   <li>formData 以 JSON 字符串落库，详情接口反序列化为对象返回；列表不返回 formData。</li>
 * </ul>
 */
@Service
public class DraftServiceImpl implements DraftService {

    private static final Logger log = LoggerFactory.getLogger(DraftServiceImpl.class);

    private static final String DEFAULT_TITLE = "未命名草稿";
    private static final int TITLE_MAX_LENGTH = 200;
    private static final int DEFAULT_RETENTION_DAYS = 30;

    private final FlowDraftMapper flowDraftMapper;
    private final FlowModelService flowModelService;

    public DraftServiceImpl(FlowDraftMapper flowDraftMapper, FlowModelService flowModelService) {
        this.flowDraftMapper = flowDraftMapper;
        this.flowModelService = flowModelService;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Long save(DraftSaveReq req) {
        CurrentUser user = requireUser();
        if (req == null) {
            throw invalid("请求体不能为空");
        }
        if (isBlank(req.getFlowCode())) {
            throw invalid("流程编码不能为空");
        }
        String flowCode = req.getFlowCode().trim();
        // 草稿只允许基于已发布流程：未发布/不存在 → 61001
        FlowModel model = flowModelService.getPublishedByCode(flowCode);
        if (model == null) {
            throw new BizException(ResultCode.FLOW_NOT_PUBLISHED.getCode(),
                    "流程未发布或已停用：" + flowCode);
        }
        String title = normalizeTitle(req.getTitle());
        String formDataJson = JsonUtils.toJson(req.getFormData() == null
                ? new LinkedHashMap<String, Object>() : req.getFormData());

        if (req.getId() != null) {
            FlowDraft exist = requireOwned(req.getId(), user.getId());
            FlowDraft update = new FlowDraft();
            update.setId(exist.getId());
            update.setFlowCode(model.getFlowCode());
            update.setFlowName(model.getFlowName());
            update.setFormCode(model.getFormCode());
            update.setTitle(title);
            update.setFormData(formDataJson);
            update.setVersionNo(Integer.valueOf(exist.getVersionNo() == null ? 1 : exist.getVersionNo().intValue() + 1));
            flowDraftMapper.updateById(update);
            log.info("[draft] 更新草稿 id={} userId={} flow={}", exist.getId(), user.getId(), model.getFlowCode());
            return exist.getId();
        }
        FlowDraft draft = new FlowDraft();
        draft.setUserId(user.getId());
        draft.setFlowCode(model.getFlowCode());
        draft.setFlowName(model.getFlowName());
        draft.setFormCode(model.getFormCode());
        draft.setTitle(title);
        draft.setFormData(formDataJson);
        draft.setVersionNo(Integer.valueOf(0));
        flowDraftMapper.insert(draft);
        log.info("[draft] 新建草稿 id={} userId={} flow={}", draft.getId(), user.getId(), model.getFlowCode());
        return draft.getId();
    }

    @Override
    public PageResult<DraftListVO> page(DraftQuery query) {
        CurrentUser user = requireUser();
        DraftQuery condition = query == null ? new DraftQuery() : query;
        Page<FlowDraft> page = PageUtils.page(condition.getPageNum(), condition.getPageSize());
        QueryWrapper<FlowDraft> wrapper = new QueryWrapper<FlowDraft>();
        // 列表只取摘要列，不加载 form_data 大字段
        wrapper.select("id", "flow_code", "flow_name", "form_code", "title", "created_time", "updated_time");
        wrapper.eq("user_id", user.getId());
        if (!isBlank(condition.getKeyword())) {
            String keyword = condition.getKeyword().trim();
            wrapper.and(w -> w.like("title", keyword).or().like("flow_name", keyword));
        }
        wrapper.orderByDesc("updated_time", "id");
        Page<FlowDraft> result = flowDraftMapper.selectPage(page, wrapper);
        List<DraftListVO> list = new ArrayList<DraftListVO>();
        for (FlowDraft row : result.getRecords()) {
            DraftListVO vo = new DraftListVO();
            vo.setId(row.getId());
            vo.setFlowCode(row.getFlowCode());
            vo.setFlowName(row.getFlowName());
            vo.setFormCode(row.getFormCode());
            vo.setTitle(row.getTitle());
            vo.setCreateTime(row.getCreatedTime());
            vo.setUpdateTime(row.getUpdatedTime());
            list.add(vo);
        }
        return new PageResult<DraftListVO>(list, result.getTotal(), result.getCurrent(), result.getSize());
    }

    @Override
    public DraftVO detail(Long id) {
        CurrentUser user = requireUser();
        FlowDraft draft = requireOwned(id, user.getId());
        DraftVO vo = new DraftVO();
        vo.setId(draft.getId());
        vo.setFlowCode(draft.getFlowCode());
        vo.setFlowName(draft.getFlowName());
        vo.setFormCode(draft.getFormCode());
        vo.setTitle(draft.getTitle());
        vo.setFormData(parseFormData(draft.getFormData()));
        vo.setCreateTime(draft.getCreatedTime());
        vo.setUpdateTime(draft.getUpdatedTime());
        return vo;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void delete(Long id) {
        CurrentUser user = requireUser();
        FlowDraft draft = requireOwned(id, user.getId());
        flowDraftMapper.deleteById(draft.getId());
        log.info("[draft] 删除草稿 id={} userId={}", draft.getId(), user.getId());
    }

    @Override
    public boolean deleteIfOwned(Long draftId, Long userId) {
        if (draftId == null || userId == null) {
            return false;
        }
        FlowDraft draft = flowDraftMapper.selectById(draftId);
        if (draft == null || !userId.equals(draft.getUserId())) {
            // 不存在或不属于当前用户：静默忽略，不阻断提交
            log.info("[draft] 提交清理跳过：草稿不存在或不属于当前用户 draftId={} userId={}", draftId, userId);
            return false;
        }
        flowDraftMapper.deleteById(draftId);
        return true;
    }

    @Override
    public int cleanExpired(int retentionDays) {
        int days = retentionDays <= 0 ? DEFAULT_RETENTION_DAYS : retentionDays;
        LocalDateTime cutoff = LocalDateTime.now().minusDays(days);
        int rows = flowDraftMapper.purgeExpired(cutoff);
        log.info("[draft] 清理超期草稿完成 retentionDays={} cutoff={} deletedRows={}", days, cutoff, rows);
        return rows;
    }

    /** 读取草稿并校验归属：不存在 40400，不属于当前用户 40300。 */
    private FlowDraft requireOwned(Long id, Long userId) {
        if (id == null) {
            throw invalid("草稿 id 不能为空");
        }
        FlowDraft draft = flowDraftMapper.selectById(id);
        if (draft == null) {
            throw new BizException(ResultCode.NOT_FOUND, "草稿不存在或已被删除");
        }
        if (!userId.equals(draft.getUserId())) {
            throw new BizException(ResultCode.FORBIDDEN, "无权操作他人的草稿");
        }
        return draft;
    }

    private String normalizeTitle(String value) {
        if (value == null || value.trim().isEmpty()) {
            return DEFAULT_TITLE;
        }
        String title = value.trim();
        if (title.length() > TITLE_MAX_LENGTH) {
            throw invalid("草稿标题长度不能超过 " + TITLE_MAX_LENGTH + " 个字符");
        }
        return title;
    }

    private Map<String, Object> parseFormData(String json) {
        if (json == null || json.trim().isEmpty()) {
            return new LinkedHashMap<String, Object>();
        }
        try {
            return JsonUtils.parseMap(json);
        } catch (RuntimeException e) {
            log.warn("[draft] formData JSON 解析失败，按空对象返回：{}", e.getMessage());
            return new LinkedHashMap<String, Object>();
        }
    }

    private CurrentUser requireUser() {
        CurrentUser user = UserContext.get();
        if (user == null || user.getId() == null) {
            throw new BizException(ResultCode.UNAUTHORIZED);
        }
        return user;
    }

    private boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }

    private BizException invalid(String detail) {
        return new BizException(ResultCode.PARAM_INVALID.getCode(), "参数校验失败：" + detail);
    }
}
