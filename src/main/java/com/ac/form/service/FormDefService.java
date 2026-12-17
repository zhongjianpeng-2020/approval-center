package com.ac.form.service;

import com.ac.common.web.PageResult;
import com.ac.form.dto.FormQuery;
import com.ac.form.dto.FormSaveReq;
import com.ac.form.dto.FormVO;
import com.ac.form.dto.FormVersionCompareVO;
import com.ac.form.dto.FormVersionDetailVO;
import com.ac.form.dto.FormVersionItemVO;
import com.ac.form.entity.FormDef;

import java.util.List;
import java.util.Map;

/**
 * 表单定义服务（PLAN 3.3 第 15-19 号）。
 */
public interface FormDefService {

    PageResult<FormVO> page(FormQuery query);

    FormVO detail(Long id);

    Long create(FormSaveReq req);

    void update(Long id, FormSaveReq req);

    /** 发布：version_no+1、status=1。 */
    void publish(Long id);

    /** 按编码取未删除表单（含草稿/停用），供流程绑定展示。 */
    FormDef getByCode(String formCode);

    /** 按编码取已发布表单（status=1），发起时使用。 */
    FormDef getPublishedByCode(String formCode);

    /** 统计 Schema 字段数；解析失败返回 0。 */
    int countFields(String schemaJson);

    /** 按 Schema 校验表单数据（必填/类型/长度/范围/正则），失败抛 40001。 */
    void validateFormData(String schemaJson, Map<String, Object> formData);

    /** 版本列表（按 versionNo 倒序）；current=true 当 versionNo == form_def.version_no。 */
    List<FormVersionItemVO> versions(Long id);

    /** 指定版本快照详情；版本不存在 40400。 */
    FormVersionDetailVO versionDetail(Long id, Integer versionNo);

    /** 两版快照对比（字段/元数据）；版本不存在 40400。 */
    FormVersionCompareVO compareVersions(Long id, Integer fromVersion, Integer toVersion);

    /** 回滚：用指定版本快照覆盖 form_def，status=0（草稿），version_no 不变；目标为当前已发布版本时 40001。 */
    void rollback(Long id, Integer versionNo);
}
