package com.ac.form.service.impl;

import com.ac.common.security.CurrentUser;
import com.ac.common.security.UserContext;
import com.ac.common.util.DefDiffUtils;
import com.ac.common.util.JsonUtils;
import com.ac.common.util.PageUtils;
import com.ac.common.web.BizException;
import com.ac.common.web.PageResult;
import com.ac.common.web.ResultCode;
import com.ac.form.dto.FormQuery;
import com.ac.form.dto.FormSaveReq;
import com.ac.form.dto.FormVO;
import com.ac.form.dto.FormVersionCompareVO;
import com.ac.form.dto.FormVersionDetailVO;
import com.ac.form.dto.FormVersionItemVO;
import com.ac.form.entity.FormDef;
import com.ac.form.entity.FormDefVersion;
import com.ac.form.mapper.FormDefMapper;
import com.ac.form.mapper.FormDefVersionMapper;
import com.ac.form.service.FormDefService;
import com.ac.form.service.FormReferenceChecker;
import com.ac.form.service.FormSchemaValidator;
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
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/**
 * 表单定义实现（PLAN 3.3 第 15-19 号、3.5）。
 * 编码重复 40900；Schema 结构非法 40001；发布 version_no+1 且 status=1；
 * 已被已发布流程引用的表单不允许改 formCode（40900）。
 */
@Service
public class FormDefServiceImpl implements FormDefService {

    private static final Logger log = LoggerFactory.getLogger(FormDefServiceImpl.class);

    private final FormDefMapper formDefMapper;
    private final FormReferenceChecker formReferenceChecker;
    private final FormDefVersionMapper formDefVersionMapper;

    public FormDefServiceImpl(FormDefMapper formDefMapper, FormReferenceChecker formReferenceChecker,
                              FormDefVersionMapper formDefVersionMapper) {
        this.formDefMapper = formDefMapper;
        this.formReferenceChecker = formReferenceChecker;
        this.formDefVersionMapper = formDefVersionMapper;
    }

    @Override
    public PageResult<FormVO> page(FormQuery query) {
        FormQuery condition = query == null ? new FormQuery() : query;
        Page<FormDef> page = PageUtils.page(condition.getPageNum(), condition.getPageSize());
        QueryWrapper<FormDef> wrapper = new QueryWrapper<FormDef>();
        String keyword = condition.getKeyword();
        if (keyword != null && !keyword.trim().isEmpty()) {
            String like = keyword.trim();
            wrapper.and(w -> w.like("form_code", like).or().like("form_name", like));
        }
        if (condition.getStatus() != null) {
            wrapper.eq("status", condition.getStatus());
        }
        wrapper.orderByAsc("id");
        Page<FormDef> result = formDefMapper.selectPage(page, wrapper);
        List<FormVO> list = new ArrayList<FormVO>();
        for (FormDef def : result.getRecords()) {
            list.add(toVO(def, false));
        }
        return new PageResult<FormVO>(list, result.getTotal(), result.getCurrent(), result.getSize());
    }

    @Override
    public FormVO detail(Long id) {
        return toVO(require(id), true);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Long create(FormSaveReq req) {
        if (req == null || isBlank(req.getFormCode())) {
            throw invalid("表单编码不能为空");
        }
        if (isBlank(req.getFormName())) {
            throw invalid("表单名称不能为空");
        }
        FormSchemaValidator.requireFields(req.getSchemaJson());
        String code = req.getFormCode().trim();
        if (formDefMapper.selectByCodeIncludeDeleted(code) != null) {
            throw new BizException(ResultCode.CONFLICT, "表单编码已存在：" + code);
        }
        FormDef def = new FormDef();
        def.setFormCode(code);
        def.setFormName(req.getFormName().trim());
        def.setVersionNo(Integer.valueOf(1));
        def.setStatus(Integer.valueOf(0));
        def.setSchemaJson(req.getSchemaJson());
        def.setRemark(req.getRemark());
        formDefMapper.insert(def);
        log.info("[form] 新增表单 id={} code={}", def.getId(), code);
        return def.getId();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void update(Long id, FormSaveReq req) {
        FormDef exist = require(id);
        if (req == null) {
            throw invalid("请求体不能为空");
        }
        FormDef update = new FormDef();
        update.setId(exist.getId());
        update.setVersionNoRow(exist.getVersionNoRow());
        if (req.getFormName() != null) {
            if (req.getFormName().trim().isEmpty()) {
                throw invalid("表单名称不能为空");
            }
            update.setFormName(req.getFormName().trim());
        }
        if (req.getSchemaJson() != null) {
            FormSchemaValidator.requireFields(req.getSchemaJson());
            update.setSchemaJson(req.getSchemaJson());
        }
        update.setRemark(req.getRemark());
        if (req.getFormCode() != null && !req.getFormCode().trim().isEmpty()
                && !req.getFormCode().trim().equals(exist.getFormCode())) {
            String newCode = req.getFormCode().trim();
            if (formReferenceChecker.isReferencedByPublishedFlow(exist.getFormCode())) {
                throw new BizException(ResultCode.CONFLICT,
                        "表单编码已被已发布流程引用，不允许修改：" + exist.getFormCode());
            }
            if (formDefMapper.selectByCodeIncludeDeleted(newCode) != null) {
                throw new BizException(ResultCode.CONFLICT, "表单编码已存在：" + newCode);
            }
            update.setFormCode(newCode);
        }
        formDefMapper.updateById(update);
        log.info("[form] 修改表单 id={}", id);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void publish(Long id) {
        FormDef exist = require(id);
        FormSchemaValidator.requireFields(exist.getSchemaJson());
        FormDef update = new FormDef();
        update.setId(exist.getId());
        update.setVersionNoRow(exist.getVersionNoRow());
        update.setStatus(Integer.valueOf(1));
        update.setVersionNo(Integer.valueOf((exist.getVersionNo() == null ? 1 : exist.getVersionNo().intValue()) + 1));
        formDefMapper.updateById(update);
        // 同一事务写入发布快照：唯一键 (form_id, version_no) 冲突抛 DuplicateKeyException，连带 version_no+1 一起回滚
        FormDefVersion snapshot = new FormDefVersion();
        snapshot.setFormId(exist.getId());
        snapshot.setFormCode(exist.getFormCode());
        snapshot.setFormName(exist.getFormName());
        snapshot.setVersionNo(update.getVersionNo());
        snapshot.setSchemaJson(exist.getSchemaJson());
        snapshot.setRemark(exist.getRemark());
        CurrentUser user = UserContext.get();
        snapshot.setPublishedBy(user != null && user.getId() != null ? user.getId() : exist.getUpdatedBy());
        snapshot.setPublishedByName(user == null ? null : user.getRealName());
        snapshot.setPublishTime(LocalDateTime.now());
        formDefVersionMapper.insert(snapshot);
        log.info("[form] 发布表单 id={} versionNo={} snapshotId={}", id, update.getVersionNo(), snapshot.getId());
    }

    @Override
    public FormDef getByCode(String formCode) {
        if (isBlank(formCode)) {
            return null;
        }
        QueryWrapper<FormDef> wrapper = new QueryWrapper<FormDef>();
        wrapper.eq("form_code", formCode.trim());
        return formDefMapper.selectOne(wrapper);
    }

    @Override
    public FormDef getPublishedByCode(String formCode) {
        FormDef def = getByCode(formCode);
        if (def == null || def.getStatus() == null || def.getStatus().intValue() != 1) {
            return null;
        }
        return def;
    }

    @Override
    public int countFields(String schemaJson) {
        return FormSchemaValidator.fieldCount(schemaJson);
    }

    @Override
    public void validateFormData(String schemaJson, Map<String, Object> formData) {
        FormSchemaValidator.validateData(schemaJson, formData);
    }

    @Override
    public List<FormVersionItemVO> versions(Long id) {
        FormDef def = require(id);
        List<FormDefVersion> rows = formDefVersionMapper.selectList(new QueryWrapper<FormDefVersion>()
                .eq("form_id", def.getId()).orderByDesc("version_no"));
        List<FormVersionItemVO> list = new ArrayList<FormVersionItemVO>();
        for (FormDefVersion row : rows) {
            FormVersionItemVO vo = new FormVersionItemVO();
            vo.setVersionNo(row.getVersionNo());
            vo.setFormName(row.getFormName());
            vo.setRemark(row.getRemark());
            vo.setPublishedByName(row.getPublishedByName());
            vo.setPublishTime(row.getPublishTime());
            vo.setCurrent(Boolean.valueOf(row.getVersionNo() != null && row.getVersionNo().equals(def.getVersionNo())));
            list.add(vo);
        }
        return list;
    }

    @Override
    public FormVersionDetailVO versionDetail(Long id, Integer versionNo) {
        FormDef def = require(id);
        FormDefVersion v = requireVersion(def.getId(), versionNo);
        FormVersionDetailVO vo = new FormVersionDetailVO();
        vo.setVersionNo(v.getVersionNo());
        vo.setFormName(v.getFormName());
        vo.setSchemaJson(v.getSchemaJson());
        vo.setRemark(v.getRemark());
        vo.setPublishedByName(v.getPublishedByName());
        vo.setPublishTime(v.getPublishTime());
        return vo;
    }

    @Override
    public FormVersionCompareVO compareVersions(Long id, Integer fromVersion, Integer toVersion) {
        FormDef def = require(id);
        FormDefVersion from = requireVersion(def.getId(), fromVersion);
        FormDefVersion to = requireVersion(def.getId(), toVersion);
        FormVersionCompareVO vo = new FormVersionCompareVO();
        vo.setFromVersion(fromVersion);
        vo.setToVersion(toVersion);
        vo.setFieldChanges(diffFields(from.getSchemaJson(), to.getSchemaJson()));
        Map<String, Object> fromMeta = new LinkedHashMap<String, Object>();
        fromMeta.put("formName", from.getFormName());
        fromMeta.put("remark", from.getRemark());
        Map<String, Object> toMeta = new LinkedHashMap<String, Object>();
        toMeta.put("formName", to.getFormName());
        toMeta.put("remark", to.getRemark());
        vo.setMetaChanges(DefDiffUtils.diff(fromMeta, toMeta, Arrays.asList("formName", "remark")));
        return vo;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void rollback(Long id, Integer versionNo) {
        FormDef def = require(id);
        FormDefVersion v = requireVersion(def.getId(), versionNo);
        if (v.getVersionNo() != null && v.getVersionNo().equals(def.getVersionNo())
                && def.getStatus() != null && def.getStatus().intValue() == 1) {
            throw new BizException(ResultCode.PARAM_INVALID.getCode(), "当前已是该版本");
        }
        CurrentUser user = UserContext.get();
        // 显式 set 保证快照里为 null 的 remark 也能覆盖；手工带 version_no_row 条件维持乐观锁，version_no 不变。
        UpdateWrapper<FormDef> wrapper = new UpdateWrapper<FormDef>();
        wrapper.set("form_name", v.getFormName())
                .set("schema_json", v.getSchemaJson())
                .set("remark", v.getRemark())
                .set("status", Integer.valueOf(0))
                .set("version_no_row", Integer.valueOf((def.getVersionNoRow() == null ? 0 : def.getVersionNoRow().intValue()) + 1))
                .set("updated_by", user == null ? def.getUpdatedBy() : user.getId())
                .set("updated_time", LocalDateTime.now())
                .eq("id", def.getId())
                .eq("version_no_row", def.getVersionNoRow());
        int rows = formDefMapper.update(null, wrapper);
        if (rows == 0) {
            throw new BizException(ResultCode.CONFLICT, "表单已被修改，请刷新后重试");
        }
        log.info("[form] 回滚表单 id={} rollbackTo={} versionNoKeep={} status=0", id, versionNo, def.getVersionNo());
    }

    private FormDefVersion selectVersion(Long formId, Integer versionNo) {
        if (formId == null || versionNo == null) {
            return null;
        }
        return formDefVersionMapper.selectOne(new QueryWrapper<FormDefVersion>()
                .eq("form_id", formId).eq("version_no", versionNo));
    }

    private FormDefVersion requireVersion(Long formId, Integer versionNo) {
        FormDefVersion version = selectVersion(formId, versionNo);
        if (version == null) {
            throw new BizException(ResultCode.NOT_FOUND, "表单版本不存在：" + versionNo);
        }
        return version;
    }

    private List<FormVersionCompareVO.FieldChange> diffFields(String fromSchema, String toSchema) {
        Map<String, Map<String, Object>> fromFields = fieldsByKey(fromSchema);
        Map<String, Map<String, Object>> toFields = fieldsByKey(toSchema);
        LinkedHashSet<String> keys = new LinkedHashSet<String>();
        keys.addAll(fromFields.keySet());
        keys.addAll(toFields.keySet());
        List<FormVersionCompareVO.FieldChange> changes = new ArrayList<FormVersionCompareVO.FieldChange>();
        for (String key : keys) {
            Map<String, Object> left = fromFields.get(key);
            Map<String, Object> right = toFields.get(key);
            FormVersionCompareVO.FieldChange change = new FormVersionCompareVO.FieldChange();
            change.setFieldKey(key);
            if (left == null) {
                change.setChangeType("ADDED");
                change.setLabel(labelOf(right, key));
                change.setFields(withoutField(DefDiffUtils.diff(null, right, orderOf(right, null)), "fieldKey"));
                changes.add(change);
            } else if (right == null) {
                change.setChangeType("REMOVED");
                change.setLabel(labelOf(left, key));
                change.setFields(withoutField(DefDiffUtils.diff(left, null, orderOf(left, null)), "fieldKey"));
                changes.add(change);
            } else {
                List<DefDiffUtils.FieldDiff> fields = withoutField(
                        DefDiffUtils.diff(left, right, orderOf(left, right)), "fieldKey");
                if (!fields.isEmpty()) {
                    change.setChangeType("CHANGED");
                    change.setLabel(labelOf(right, key));
                    change.setFields(fields);
                    changes.add(change);
                }
            }
        }
        return changes;
    }

    /** 解析 schemaJson.fields，按 fieldKey 对齐（保持出现顺序）。 */
    private Map<String, Map<String, Object>> fieldsByKey(String schemaJson) {
        Map<String, Map<String, Object>> result = new LinkedHashMap<String, Map<String, Object>>();
        List<Map<String, Object>> fields;
        try {
            Map<String, Object> root = JsonUtils.parseMap(schemaJson);
            fields = new ArrayList<Map<String, Object>>();
            Object rawFields = root.get("fields");
            if (rawFields instanceof List) {
                for (Object item : (List<?>) rawFields) {
                    if (item instanceof Map) {
                        Map<String, Object> field = new LinkedHashMap<String, Object>();
                        for (Map.Entry<?, ?> entry : ((Map<?, ?>) item).entrySet()) {
                            field.put(String.valueOf(entry.getKey()), entry.getValue());
                        }
                        fields.add(field);
                    }
                }
            }
        } catch (RuntimeException e) {
            throw new BizException(ResultCode.PARAM_INVALID.getCode(), "表单 Schema 解析失败：" + e.getMessage());
        }
        for (Map<String, Object> field : fields) {
            Object key = field.get("fieldKey");
            if (key != null) {
                result.put(String.valueOf(key), field);
            }
        }
        return result;
    }

    private List<String> orderOf(Map<String, Object> left, Map<String, Object> right) {
        LinkedHashSet<String> keys = new LinkedHashSet<String>();
        if (left != null) {
            keys.addAll(left.keySet());
        }
        if (right != null) {
            keys.addAll(right.keySet());
        }
        return new ArrayList<String>(keys);
    }

    private String labelOf(Map<String, Object> field, String fieldKey) {
        Object label = field == null ? null : field.get("label");
        if (label == null || String.valueOf(label).trim().isEmpty()) {
            return fieldKey;
        }
        return String.valueOf(label);
    }

    private List<DefDiffUtils.FieldDiff> withoutField(List<DefDiffUtils.FieldDiff> fields, String excluded) {
        List<DefDiffUtils.FieldDiff> result = new ArrayList<DefDiffUtils.FieldDiff>();
        for (DefDiffUtils.FieldDiff field : fields) {
            if (!excluded.equals(field.getField())) {
                result.add(field);
            }
        }
        return result;
    }

    private FormDef require(Long id) {
        FormDef def = id == null ? null : formDefMapper.selectById(id);
        if (def == null) {
            throw new BizException(ResultCode.NOT_FOUND, "表单不存在");
        }
        return def;
    }

    private FormVO toVO(FormDef def, boolean withSchema) {
        FormVO vo = new FormVO();
        vo.setId(def.getId());
        vo.setFormCode(def.getFormCode());
        vo.setFormName(def.getFormName());
        vo.setVersionNo(def.getVersionNo());
        vo.setStatus(def.getStatus());
        vo.setRemark(def.getRemark());
        vo.setUpdatedTime(def.getUpdatedTime());
        vo.setFieldCount(Integer.valueOf(FormSchemaValidator.fieldCount(def.getSchemaJson())));
        if (withSchema) {
            vo.setSchemaJson(def.getSchemaJson());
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
