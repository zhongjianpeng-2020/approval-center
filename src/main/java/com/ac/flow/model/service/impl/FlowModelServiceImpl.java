package com.ac.flow.model.service.impl;

import com.ac.common.security.CurrentUser;
import com.ac.common.security.UserContext;
import com.ac.common.util.DefDiffUtils;
import com.ac.common.util.JsonUtils;
import com.ac.common.util.PageUtils;
import com.ac.common.web.BizException;
import com.ac.common.web.PageResult;
import com.ac.common.web.ResultCode;
import com.ac.flow.engine.EdgeDef;
import com.ac.flow.engine.FlowDsl;
import com.ac.flow.engine.FlowDslValidator;
import com.ac.flow.engine.NodeDef;
import com.ac.flow.model.dto.FlowModelSaveReq;
import com.ac.flow.model.dto.FlowFormSchemaVO;
import com.ac.flow.model.dto.FlowModelVO;
import com.ac.flow.model.dto.FlowQuery;
import com.ac.flow.model.dto.FlowStartableVO;
import com.ac.flow.model.dto.FlowVersionCompareVO;
import com.ac.flow.model.dto.FlowVersionDetailVO;
import com.ac.flow.model.dto.FlowVersionItemVO;
import com.ac.flow.model.entity.FlowModel;
import com.ac.flow.model.entity.FlowModelVersion;
import com.ac.flow.model.mapper.FlowModelMapper;
import com.ac.flow.model.mapper.FlowModelVersionMapper;
import com.ac.flow.model.service.FlowModelService;
import com.ac.form.entity.FormDef;
import com.ac.form.service.FormDefService;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/**
 * 流程模型实现（PLAN 3.3 第 20-26 号、5.2、5.7）。
 */
@Service
public class FlowModelServiceImpl implements FlowModelService {

    private static final Logger log = LoggerFactory.getLogger(FlowModelServiceImpl.class);

    /** 节点逐字段比较顺序（nodeCode 为对齐键，不计入 fields）。 */
    private static final List<String> NODE_FIELDS = Arrays.asList("nodeName", "nodeType", "approverRule",
            "signMode", "allowReturn", "dueHours", "callbackUrl", "callbackMethod", "callbackHeaders",
            "callbackBody", "callbackTimeoutSeconds");

    /** 连线逐字段比较顺序（from/to 为对齐键，不计入 fields）。 */
    private static final List<String> EDGE_FIELDS = Arrays.asList("edgeType", "priority", "logic", "expressions");

    /** 版本元数据比较顺序。 */
    private static final List<String> OTHER_FIELDS = Arrays.asList("flowName", "category", "formCode", "remark");

    private final FlowModelMapper flowModelMapper;
    private final FlowDslValidator flowDslValidator;
    private final FormDefService formDefService;
    private final FlowModelVersionMapper flowModelVersionMapper;

    public FlowModelServiceImpl(FlowModelMapper flowModelMapper, FlowDslValidator flowDslValidator,
                                FormDefService formDefService, FlowModelVersionMapper flowModelVersionMapper) {
        this.flowModelMapper = flowModelMapper;
        this.flowDslValidator = flowDslValidator;
        this.formDefService = formDefService;
        this.flowModelVersionMapper = flowModelVersionMapper;
    }

    @Override
    public PageResult<FlowModelVO> page(FlowQuery query) {
        FlowQuery condition = query == null ? new FlowQuery() : query;
        Page<FlowModel> page = PageUtils.page(condition.getPageNum(), condition.getPageSize());
        QueryWrapper<FlowModel> wrapper = new QueryWrapper<FlowModel>();
        String keyword = condition.getKeyword();
        if (keyword != null && !keyword.trim().isEmpty()) {
            String like = keyword.trim();
            wrapper.and(w -> w.like("flow_code", like).or().like("flow_name", like));
        }
        if (condition.getStatus() != null) {
            wrapper.eq("status", condition.getStatus());
        }
        wrapper.orderByAsc("id");
        Page<FlowModel> result = flowModelMapper.selectPage(page, wrapper);
        Map<String, String> formNames = new HashMap<String, String>();
        List<FlowModelVO> list = new ArrayList<FlowModelVO>();
        for (FlowModel model : result.getRecords()) {
            list.add(toVO(model, false, formNames));
        }
        return new PageResult<FlowModelVO>(list, result.getTotal(), result.getCurrent(), result.getSize());
    }

    @Override
    public FlowModelVO detail(Long id) {
        return toVO(require(id), true, new HashMap<String, String>());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Long create(FlowModelSaveReq req) {
        if (req == null || isBlank(req.getFlowCode())) {
            throw invalid("流程编码不能为空");
        }
        if (isBlank(req.getFlowName())) {
            throw invalid("流程名称不能为空");
        }
        if (isBlank(req.getFormCode())) {
            throw invalid("请选择绑定表单");
        }
        if (isBlank(req.getNodeJson())) {
            throw invalid("流程定义不能为空");
        }
        String code = req.getFlowCode().trim();
        if (flowModelMapper.countByCodeIncludeDeleted(code) > 0) {
            throw new BizException(ResultCode.CONFLICT, "流程编码已存在：" + code);
        }
        requireForm(req.getFormCode());
        requireJson(req.getNodeJson());
        FlowModel model = new FlowModel();
        model.setFlowCode(code);
        model.setFlowName(req.getFlowName().trim());
        model.setCategory(req.getCategory());
        model.setFormCode(req.getFormCode().trim());
        model.setNodeJson(req.getNodeJson());
        model.setAllowWithdraw(req.getAllowWithdraw() == null ? Integer.valueOf(1) : req.getAllowWithdraw());
        model.setRemark(req.getRemark());
        model.setStatus(Integer.valueOf(0));
        model.setVersionNo(Integer.valueOf(1));
        flowModelMapper.insert(model);
        log.info("[flow] 新增流程模型 id={} code={}", model.getId(), code);
        return model.getId();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void update(Long id, FlowModelSaveReq req) {
        FlowModel exist = require(id);
        if (req == null) {
            throw invalid("请求体不能为空");
        }
        FlowModel update = new FlowModel();
        update.setId(exist.getId());
        update.setVersionNoRow(exist.getVersionNoRow());
        if (req.getFlowName() != null) {
            if (req.getFlowName().trim().isEmpty()) {
                throw invalid("流程名称不能为空");
            }
            update.setFlowName(req.getFlowName().trim());
        }
        update.setCategory(req.getCategory());
        if (req.getFormCode() != null && !req.getFormCode().trim().isEmpty()) {
            requireForm(req.getFormCode());
            update.setFormCode(req.getFormCode().trim());
        }
        if (req.getNodeJson() != null) {
            requireJson(req.getNodeJson());
            update.setNodeJson(req.getNodeJson());
        }
        if (req.getAllowWithdraw() != null) {
            update.setAllowWithdraw(req.getAllowWithdraw());
        }
        update.setRemark(req.getRemark());
        flowModelMapper.updateById(update);
        log.info("[flow] 修改流程模型 id={}", id);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void publish(Long id) {
        FlowModel exist = require(id);
        FlowDsl dsl;
        try {
            dsl = FlowDsl.parse(exist.getNodeJson());
        } catch (RuntimeException e) {
            throw new BizException(ResultCode.FLOW_DEF_ILLEGAL.getCode(),
                    "流程定义非法：JSON 无法解析（" + e.getMessage() + "）");
        }
        // PLAN 5.7 九项静态校验，任一失败抛 61008 并把首个失败项写进 msg
        flowDslValidator.validate(dsl, exist.getFormCode());
        FlowModel update = new FlowModel();
        update.setId(exist.getId());
        update.setVersionNoRow(exist.getVersionNoRow());
        update.setStatus(Integer.valueOf(1));
        update.setVersionNo(Integer.valueOf((exist.getVersionNo() == null ? 1 : exist.getVersionNo().intValue()) + 1));
        flowModelMapper.updateById(update);
        // 同一事务写入发布快照：唯一键 (flow_code, version_no) 冲突抛 DuplicateKeyException，连带 version_no+1 一起回滚
        flowModelVersionMapper.insert(buildSnapshot(exist, update.getVersionNo()));
        log.info("[flow] 发布流程模型 id={} code={} versionNo={}", id, exist.getFlowCode(), update.getVersionNo());
    }

    private FlowModelVersion buildSnapshot(FlowModel exist, Integer versionNo) {
        FlowModelVersion snapshot = new FlowModelVersion();
        snapshot.setFlowCode(exist.getFlowCode());
        snapshot.setVersionNo(versionNo);
        snapshot.setFlowName(exist.getFlowName());
        snapshot.setCategory(exist.getCategory());
        snapshot.setFormCode(exist.getFormCode());
        snapshot.setNodeJson(exist.getNodeJson());
        snapshot.setRemark(exist.getRemark());
        CurrentUser user = UserContext.get();
        snapshot.setPublishedBy(user != null && user.getId() != null ? user.getId() : exist.getUpdatedBy());
        snapshot.setPublishedByName(user == null ? null : user.getRealName());
        snapshot.setPublishTime(LocalDateTime.now());
        return snapshot;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void disable(Long id) {
        FlowModel exist = require(id);
        FlowModel update = new FlowModel();
        update.setId(exist.getId());
        update.setVersionNoRow(exist.getVersionNoRow());
        update.setStatus(Integer.valueOf(2));
        flowModelMapper.updateById(update);
        log.info("[flow] 停用流程模型 id={}", id);
    }

    @Override
    public List<FlowStartableVO> listStartable() {
        QueryWrapper<FlowModel> wrapper = new QueryWrapper<FlowModel>();
        wrapper.eq("status", Integer.valueOf(1));
        wrapper.orderByAsc("id");
        List<FlowModel> models = flowModelMapper.selectList(wrapper);
        List<FlowStartableVO> list = new ArrayList<FlowStartableVO>();
        for (FlowModel model : models) {
            FlowStartableVO vo = new FlowStartableVO();
            vo.setFlowCode(model.getFlowCode());
            vo.setFlowName(model.getFlowName());
            vo.setCategory(model.getCategory());
            vo.setFormCode(model.getFormCode());
            vo.setRemark(model.getRemark());
            FormDef form = formDefService.getByCode(model.getFormCode());
            if (form != null) {
                vo.setFormName(form.getFormName());
                vo.setFieldCount(Integer.valueOf(formDefService.countFields(form.getSchemaJson())));
            } else {
                vo.setFieldCount(Integer.valueOf(0));
            }
            list.add(vo);
        }
        return list;
    }

    @Override
    public FlowModel getByCode(String flowCode) {
        if (isBlank(flowCode)) {
            return null;
        }
        QueryWrapper<FlowModel> wrapper = new QueryWrapper<FlowModel>();
        wrapper.eq("flow_code", flowCode.trim());
        return flowModelMapper.selectOne(wrapper);
    }

    @Override
    public FlowModel getPublishedByCode(String flowCode) {
        FlowModel model = getByCode(flowCode);
        if (model == null || model.getStatus() == null || model.getStatus().intValue() != 1) {
            return null;
        }
        return model;
    }

    @Override
    public FlowFormSchemaVO formSchema(String flowCode) {
        if (isBlank(flowCode)) {
            throw invalid("流程编码不能为空");
        }
        FlowModel model = getPublishedByCode(flowCode);
        if (model == null) {
            throw new BizException(ResultCode.FLOW_NOT_PUBLISHED.getCode(),
                    "流程未发布或已停用：" + flowCode.trim());
        }
        FormDef form = formDefService.getPublishedByCode(model.getFormCode());
        if (form == null) {
            throw new BizException(ResultCode.FLOW_NOT_PUBLISHED.getCode(),
                    "流程未发布或已停用：绑定的表单不可用 " + model.getFormCode());
        }
        FlowFormSchemaVO vo = new FlowFormSchemaVO();
        vo.setFlowCode(model.getFlowCode());
        vo.setFlowName(model.getFlowName());
        vo.setFormCode(form.getFormCode());
        vo.setFormName(form.getFormName());
        vo.setFormSchema(form.getSchemaJson());
        return vo;
    }

    @Override
    public List<FlowVersionItemVO> versions(Long id) {
        FlowModel model = require(id);
        List<FlowModelVersion> rows = flowModelVersionMapper.selectList(new QueryWrapper<FlowModelVersion>()
                .eq("flow_code", model.getFlowCode()).orderByDesc("version_no"));
        List<FlowVersionItemVO> list = new ArrayList<FlowVersionItemVO>();
        for (FlowModelVersion row : rows) {
            FlowVersionItemVO vo = new FlowVersionItemVO();
            vo.setVersionNo(row.getVersionNo());
            vo.setFlowName(row.getFlowName());
            vo.setFormCode(row.getFormCode());
            vo.setRemark(row.getRemark());
            vo.setPublishedBy(row.getPublishedBy() == null ? null : String.valueOf(row.getPublishedBy()));
            vo.setPublishedByName(row.getPublishedByName());
            vo.setPublishTime(row.getPublishTime());
            vo.setCurrent(Boolean.valueOf(row.getVersionNo() != null && row.getVersionNo().equals(model.getVersionNo())));
            list.add(vo);
        }
        return list;
    }

    @Override
    public FlowVersionDetailVO versionDetail(Long id, Integer versionNo) {
        FlowModel model = require(id);
        FlowModelVersion v = requireVersion(model.getFlowCode(), versionNo);
        String nodeJson = v.getNodeJson();
        try {
            // 快照内容也应能被解析为 DSL，坏数据不静默返回
            FlowDsl.parse(nodeJson);
        } catch (RuntimeException e) {
            throw new BizException(ResultCode.FLOW_DEF_ILLEGAL.getCode(),
                    "流程定义非法：版本 " + versionNo + " JSON 无法解析（" + e.getMessage() + "）");
        }
        FlowVersionDetailVO vo = new FlowVersionDetailVO();
        vo.setVersionNo(v.getVersionNo());
        vo.setFlowName(v.getFlowName());
        vo.setCategory(v.getCategory());
        vo.setFormCode(v.getFormCode());
        vo.setNodeJson(nodeJson);
        vo.setRemark(v.getRemark());
        vo.setPublishedBy(v.getPublishedBy() == null ? null : String.valueOf(v.getPublishedBy()));
        vo.setPublishedByName(v.getPublishedByName());
        vo.setPublishTime(v.getPublishTime());
        return vo;
    }

    @Override
    public FlowVersionCompareVO compareVersions(Long id, Integer fromVersion, Integer toVersion) {
        FlowModel model = require(id);
        FlowModelVersion from = requireVersion(model.getFlowCode(), fromVersion);
        FlowModelVersion to = requireVersion(model.getFlowCode(), toVersion);
        FlowDsl fromDsl = parseVersionDsl(from.getNodeJson(), fromVersion);
        FlowDsl toDsl = parseVersionDsl(to.getNodeJson(), toVersion);
        FlowVersionCompareVO vo = new FlowVersionCompareVO();
        vo.setFromVersion(fromVersion);
        vo.setToVersion(toVersion);
        vo.setNodeChanges(diffNodes(fromDsl, toDsl));
        vo.setEdgeChanges(diffEdges(fromDsl, toDsl));
        vo.setOtherChanges(DefDiffUtils.diff(otherFields(from), otherFields(to), OTHER_FIELDS));
        return vo;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void rollback(Long id, Integer versionNo) {
        FlowModel model = require(id);
        FlowModelVersion v = requireVersion(model.getFlowCode(), versionNo);
        if (v.getVersionNo() != null && v.getVersionNo().equals(model.getVersionNo())
                && model.getStatus() != null && model.getStatus().intValue() == 1) {
            throw new BizException(ResultCode.PARAM_INVALID.getCode(), "当前已是该版本");
        }
        CurrentUser user = UserContext.get();
        // 用 UpdateWrapper 显式 set，保证快照里为 null 的 category/remark 也能覆盖回当前模型；
        // 手工带 version_no_row 条件维持乐观锁语义，version_no（业务版本）保持不变（之后发布再 +1）。
        UpdateWrapper<FlowModel> wrapper = new UpdateWrapper<FlowModel>();
        wrapper.set("flow_name", v.getFlowName())
                .set("category", v.getCategory())
                .set("form_code", v.getFormCode())
                .set("node_json", v.getNodeJson())
                .set("remark", v.getRemark())
                .set("status", Integer.valueOf(0))
                .set("version_no_row", Integer.valueOf((model.getVersionNoRow() == null ? 0 : model.getVersionNoRow().intValue()) + 1))
                .set("updated_by", user == null ? model.getUpdatedBy() : user.getId())
                .set("updated_time", LocalDateTime.now())
                .eq("id", model.getId())
                .eq("version_no_row", model.getVersionNoRow());
        int rows = flowModelMapper.update(null, wrapper);
        if (rows == 0) {
            throw new BizException(ResultCode.CONFLICT, "流程模型已被修改，请刷新后重试");
        }
        log.info("[flow] 回滚流程模型 id={} code={} rollbackTo={} versionNoKeep={} status=0",
                id, model.getFlowCode(), versionNo, model.getVersionNo());
    }

    @Override
    public FlowDsl getDslForInstance(String flowCode, Integer versionNo) {
        String nodeJson = null;
        FlowModelVersion snapshot = selectVersion(flowCode, versionNo);
        if (snapshot != null) {
            nodeJson = snapshot.getNodeJson();
        }
        if (nodeJson == null) {
            // 老数据/未回填：回退 flow_model 当前 node_json
            FlowModel model = getByCode(flowCode);
            if (model == null) {
                throw new BizException(ResultCode.NEXT_NODE_FAILED.getCode(),
                        "下一节点解析失败：流程模型不存在 " + flowCode);
            }
            nodeJson = model.getNodeJson();
        }
        return FlowDsl.parse(nodeJson);
    }

    private FlowModelVersion selectVersion(String flowCode, Integer versionNo) {
        if (flowCode == null || versionNo == null) {
            return null;
        }
        return flowModelVersionMapper.selectOne(new QueryWrapper<FlowModelVersion>()
                .eq("flow_code", flowCode).eq("version_no", versionNo));
    }

    private FlowModelVersion requireVersion(String flowCode, Integer versionNo) {
        FlowModelVersion version = selectVersion(flowCode, versionNo);
        if (version == null) {
            throw new BizException(ResultCode.NOT_FOUND, "流程版本不存在：" + versionNo);
        }
        return version;
    }

    private FlowDsl parseVersionDsl(String nodeJson, Integer versionNo) {
        try {
            return FlowDsl.parse(nodeJson);
        } catch (RuntimeException e) {
            throw new BizException(ResultCode.FLOW_DEF_ILLEGAL.getCode(),
                    "流程定义非法：版本 " + versionNo + " JSON 无法解析（" + e.getMessage() + "）");
        }
    }

    private Map<String, Object> otherFields(FlowModelVersion v) {
        Map<String, Object> map = new LinkedHashMap<String, Object>();
        map.put("flowName", v.getFlowName());
        map.put("category", v.getCategory());
        map.put("formCode", v.getFormCode());
        map.put("remark", v.getRemark());
        return map;
    }

    private List<FlowVersionCompareVO.NodeChange> diffNodes(FlowDsl fromDsl, FlowDsl toDsl) {
        Map<String, NodeDef> fromNodes = new LinkedHashMap<String, NodeDef>();
        for (NodeDef node : fromDsl.getNodes()) {
            fromNodes.put(node.getNodeCode(), node);
        }
        Map<String, NodeDef> toNodes = new LinkedHashMap<String, NodeDef>();
        for (NodeDef node : toDsl.getNodes()) {
            toNodes.put(node.getNodeCode(), node);
        }
        LinkedHashSet<String> codes = new LinkedHashSet<String>();
        codes.addAll(fromNodes.keySet());
        codes.addAll(toNodes.keySet());
        List<FlowVersionCompareVO.NodeChange> changes = new ArrayList<FlowVersionCompareVO.NodeChange>();
        for (String code : codes) {
            NodeDef left = fromNodes.get(code);
            NodeDef right = toNodes.get(code);
            FlowVersionCompareVO.NodeChange change = new FlowVersionCompareVO.NodeChange();
            change.setNodeCode(code);
            if (left == null) {
                change.setChangeType("ADDED");
                change.setNodeName(right.getNodeName());
                change.setFields(withoutField(DefDiffUtils.diff(null, right, NODE_FIELDS), "nodeCode"));
                changes.add(change);
            } else if (right == null) {
                change.setChangeType("REMOVED");
                change.setNodeName(left.getNodeName());
                change.setFields(withoutField(DefDiffUtils.diff(left, null, NODE_FIELDS), "nodeCode"));
                changes.add(change);
            } else {
                List<DefDiffUtils.FieldDiff> fields = withoutField(DefDiffUtils.diff(left, right, NODE_FIELDS), "nodeCode");
                if (!fields.isEmpty()) {
                    change.setChangeType("CHANGED");
                    change.setNodeName(right.getNodeName());
                    change.setFields(fields);
                    changes.add(change);
                }
            }
        }
        return changes;
    }

    /**
     * 连线对齐：按 (from + "->" + to) 分组；组内先按 edgeType 精确配对（同起止点多条不同 edgeType 时能区分），
     * 剩余连线按出现顺序配对为 CHANGED（这样单条连线改 edgeType 会体现为 CHANGED 而不是删+增）。
     */
    private List<FlowVersionCompareVO.EdgeChange> diffEdges(FlowDsl fromDsl, FlowDsl toDsl) {
        Map<String, List<EdgeDef>> fromGroups = groupEdges(fromDsl.getEdges());
        Map<String, List<EdgeDef>> toGroups = groupEdges(toDsl.getEdges());
        LinkedHashSet<String> keys = new LinkedHashSet<String>();
        keys.addAll(fromGroups.keySet());
        keys.addAll(toGroups.keySet());
        List<FlowVersionCompareVO.EdgeChange> changes = new ArrayList<FlowVersionCompareVO.EdgeChange>();
        for (String key : keys) {
            List<EdgeDef> left = new ArrayList<EdgeDef>(fromGroups.getOrDefault(key, Collections.<EdgeDef>emptyList()));
            List<EdgeDef> right = new ArrayList<EdgeDef>(toGroups.getOrDefault(key, Collections.<EdgeDef>emptyList()));
            // 第一轮：同 edgeType 精确配对
            Iterator<EdgeDef> itLeft = left.iterator();
            while (itLeft.hasNext()) {
                EdgeDef a = itLeft.next();
                String type = FlowDsl.edgeTypeOf(a);
                Iterator<EdgeDef> itRight = right.iterator();
                while (itRight.hasNext()) {
                    EdgeDef b = itRight.next();
                    if (type.equals(FlowDsl.edgeTypeOf(b))) {
                        addEdgePair(changes, a, b);
                        itRight.remove();
                        itLeft.remove();
                        break;
                    }
                }
            }
            // 第二轮：剩余按顺序配对（可能是 edgeType 变化）
            int pairs = Math.min(left.size(), right.size());
            for (int i = 0; i < pairs; i++) {
                addEdgePair(changes, left.get(i), right.get(i));
            }
            for (int i = pairs; i < left.size(); i++) {
                EdgeDef a = left.get(i);
                FlowVersionCompareVO.EdgeChange change = new FlowVersionCompareVO.EdgeChange();
                change.setChangeType("REMOVED");
                change.setFrom(a.getFrom());
                change.setTo(a.getTo());
                change.setEdgeType(FlowDsl.edgeTypeOf(a));
                change.setFromEdgeType(FlowDsl.edgeTypeOf(a));
                change.setToEdgeType(null);
                change.setFields(withoutFields(DefDiffUtils.diff(a, null, EDGE_FIELDS), "from", "to"));
                changes.add(change);
            }
            for (int i = pairs; i < right.size(); i++) {
                EdgeDef b = right.get(i);
                FlowVersionCompareVO.EdgeChange change = new FlowVersionCompareVO.EdgeChange();
                change.setChangeType("ADDED");
                change.setFrom(b.getFrom());
                change.setTo(b.getTo());
                change.setEdgeType(FlowDsl.edgeTypeOf(b));
                change.setFromEdgeType(null);
                change.setToEdgeType(FlowDsl.edgeTypeOf(b));
                change.setFields(withoutFields(DefDiffUtils.diff(null, b, EDGE_FIELDS), "from", "to"));
                changes.add(change);
            }
        }
        return changes;
    }

    private void addEdgePair(List<FlowVersionCompareVO.EdgeChange> changes, EdgeDef left, EdgeDef right) {
        List<DefDiffUtils.FieldDiff> fields = withoutFields(DefDiffUtils.diff(left, right, EDGE_FIELDS), "from", "to");
        if (fields.isEmpty()) {
            return;
        }
        FlowVersionCompareVO.EdgeChange change = new FlowVersionCompareVO.EdgeChange();
        change.setChangeType("CHANGED");
        change.setFrom(right.getFrom());
        change.setTo(right.getTo());
        change.setEdgeType(FlowDsl.edgeTypeOf(right));
        change.setFromEdgeType(FlowDsl.edgeTypeOf(left));
        change.setToEdgeType(FlowDsl.edgeTypeOf(right));
        change.setFields(fields);
        changes.add(change);
    }

    private Map<String, List<EdgeDef>> groupEdges(List<EdgeDef> edges) {
        Map<String, List<EdgeDef>> groups = new LinkedHashMap<String, List<EdgeDef>>();
        for (EdgeDef edge : edges) {
            String key = edge.getFrom() + "->" + edge.getTo();
            List<EdgeDef> list = groups.get(key);
            if (list == null) {
                list = new ArrayList<EdgeDef>();
                groups.put(key, list);
            }
            list.add(edge);
        }
        return groups;
    }

    private List<DefDiffUtils.FieldDiff> withoutField(List<DefDiffUtils.FieldDiff> fields, String field) {
        return withoutFields(fields, field);
    }

    private List<DefDiffUtils.FieldDiff> withoutFields(List<DefDiffUtils.FieldDiff> fields, String... excluded) {
        List<DefDiffUtils.FieldDiff> result = new ArrayList<DefDiffUtils.FieldDiff>();
        for (DefDiffUtils.FieldDiff field : fields) {
            boolean skip = false;
            for (String name : excluded) {
                if (name.equals(field.getField())) {
                    skip = true;
                    break;
                }
            }
            if (!skip) {
                result.add(field);
            }
        }
        return result;
    }

    private FlowModel require(Long id) {
        FlowModel model = id == null ? null : flowModelMapper.selectById(id);
        if (model == null) {
            throw new BizException(ResultCode.NOT_FOUND, "流程模型不存在");
        }
        return model;
    }

    private void requireForm(String formCode) {
        FormDef form = formDefService.getByCode(formCode);
        if (form == null) {
            throw invalid("绑定的表单不存在：" + formCode);
        }
    }

    private void requireJson(String nodeJson) {
        if (!JsonUtils.isJson(nodeJson)) {
            throw invalid("流程定义 JSON 不合法");
        }
    }

    private FlowModelVO toVO(FlowModel model, boolean withNodeJson, Map<String, String> formNames) {
        FlowModelVO vo = new FlowModelVO();
        vo.setId(model.getId());
        vo.setFlowCode(model.getFlowCode());
        vo.setFlowName(model.getFlowName());
        vo.setCategory(model.getCategory());
        vo.setFormCode(model.getFormCode());
        vo.setVersionNo(model.getVersionNo());
        vo.setStatus(model.getStatus());
        vo.setAllowWithdraw(model.getAllowWithdraw());
        vo.setRemark(model.getRemark());
        vo.setUpdatedTime(model.getUpdatedTime());
        String formCode = model.getFormCode();
        if (formCode != null) {
            String formName = formNames.get(formCode);
            if (formName == null) {
                FormDef form = formDefService.getByCode(formCode);
                formName = form == null ? "" : form.getFormName();
                formNames.put(formCode, formName);
            }
            vo.setFormName(formName);
        }
        if (withNodeJson) {
            vo.setNodeJson(model.getNodeJson());
        }
        return vo;
    }

    private boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }

    private BizException invalid(String detail) {
        return new BizException(ResultCode.PARAM_INVALID.getCode(), "参数校验失败：" + detail);
    }
}
