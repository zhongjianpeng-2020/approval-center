package com.ac.system.service.impl;

import com.ac.common.web.BizException;
import com.ac.common.web.ResultCode;
import com.ac.system.dto.DictItemVO;
import com.ac.system.dto.DictSaveReq;
import com.ac.system.dto.DictTypeVO;
import com.ac.system.entity.SysDict;
import com.ac.system.mapper.SysDictMapper;
import com.ac.system.service.DictService;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;

/**
 * 字典实现（PLAN 3.3 第 14 号 + 字典管理增删改查）：
 * 1) listByType：按 dictType 取字典项。默认只返回启用项（status=1，保持发起页/详情页的既有语义），
 *    传 all=true 返回该类型下全部未删除项（含停用，供字典管理页回显），传 status=0/1 按状态过滤；
 * 2) listTypes：按 dict_type 分组计数（仅未逻辑删除）；
 * 3) create / update / delete：字典维护，写操作走 MyBatis-Plus 逻辑删除；
 * 4) 唯一键 uk_sys_dict(dict_type, dict_code) 不含 deleted，唯一性校验用原生 SQL 连已删行一起查。
 */
@Service
public class DictServiceImpl implements DictService {

    private static final Logger log = LoggerFactory.getLogger(DictServiceImpl.class);

    /** 与 db schema 的列长度一致，超长在业务层返回 40001，不让数据库抛 50000。 */
    private static final int MAX_TYPE_LENGTH = 50;
    private static final int MAX_CODE_LENGTH = 50;
    private static final int MAX_LABEL_LENGTH = 100;
    private static final int MAX_TAG_LENGTH = 20;

    private final SysDictMapper sysDictMapper;

    public DictServiceImpl(SysDictMapper sysDictMapper) {
        this.sysDictMapper = sysDictMapper;
    }

    @Override
    public List<DictItemVO> listByType(String dictType, Integer status, Boolean all) {
        if (dictType == null || dictType.trim().isEmpty()) {
            throw new BizException(ResultCode.PARAM_INVALID, "参数校验失败：字典类型不能为空");
        }
        QueryWrapper<SysDict> wrapper = new QueryWrapper<SysDict>();
        wrapper.eq("dict_type", dictType.trim());
        if (Boolean.TRUE.equals(all)) {
            // 管理页回显：全部未删除项都返回（含停用），不再过滤 status
        } else if (status != null) {
            checkStatus(status);
            wrapper.eq("status", status);
        } else {
            // 既有语义：发起页 / 详情页 / 模板页取选项，只返回启用项
            wrapper.eq("status", Integer.valueOf(1));
        }
        wrapper.orderByAsc("sort_no").orderByAsc("id");
        List<SysDict> dicts = sysDictMapper.selectList(wrapper);
        List<DictItemVO> list = new ArrayList<DictItemVO>(dicts.size());
        for (SysDict dict : dicts) {
            list.add(toVO(dict));
        }
        return list;
    }

    /** 字典类型汇总：按 dictType 分组计数，仅未逻辑删除。 */
    @Override
    public List<DictTypeVO> listTypes() {
        return sysDictMapper.countGroupByType();
    }

    /**
     * 新增字典项（POST /api/v1/dicts）：dictType / dictCode / dictLabel 必填；
     * (dictType, dictCode) 唯一（含已逻辑删除行，重复 40900，被已删除记录占用时明确说明）；
     * sortNo 缺省 0，status 缺省 1，tagType 可空。
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public Long create(DictSaveReq req) {
        if (req == null) {
            throw new BizException(ResultCode.PARAM_INVALID, "参数校验失败：请求体不能为空");
        }
        String dictType = requireText(req.getDictType(), "字典类型", MAX_TYPE_LENGTH);
        String dictCode = requireText(req.getDictCode(), "字典编码", MAX_CODE_LENGTH);
        String dictLabel = requireText(req.getDictLabel(), "字典标签", MAX_LABEL_LENGTH);
        Integer status = req.getStatus() == null ? Integer.valueOf(1) : req.getStatus();
        checkStatus(status);
        String tagType = normalizeTagType(req.getTagType());
        if (sysDictMapper.countByTypeAndCodeIncludeDeleted(dictType, dictCode) > 0) {
            throw conflictDictTypeCode(dictType, dictCode);
        }

        SysDict dict = new SysDict();
        dict.setDictType(dictType);
        dict.setDictCode(dictCode);
        dict.setDictLabel(dictLabel);
        dict.setSortNo(req.getSortNo() == null ? Integer.valueOf(0) : req.getSortNo());
        dict.setTagType(tagType);
        dict.setStatus(status);
        sysDictMapper.insert(dict);
        log.info("[dict] 新增字典项 id={} type={} code={} label={}", dict.getId(), dictType, dictCode, dictLabel);
        return dict.getId();
    }

    /**
     * 修改字典项（PUT /api/v1/dicts/{id}）：dictType / dictCode 不可修改（请求体即使带上也一律忽略）；
     * dictLabel / sortNo / tagType / status 不传（null）= 不改；tagType 传 "" 表示清空。
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void update(Long id, DictSaveReq req) {
        SysDict exist = id == null ? null : sysDictMapper.selectById(id);
        if (exist == null) {
            throw new BizException(ResultCode.NOT_FOUND, "字典项不存在");
        }
        if (req == null) {
            throw new BizException(ResultCode.PARAM_INVALID, "参数校验失败：请求体不能为空");
        }
        String dictLabel = req.getDictLabel() == null
                ? exist.getDictLabel() : requireText(req.getDictLabel(), "字典标签", MAX_LABEL_LENGTH);
        Integer status = req.getStatus() == null ? exist.getStatus() : req.getStatus();
        checkStatus(status);
        Integer sortNo = req.getSortNo() == null ? exist.getSortNo() : req.getSortNo();

        SysDict update = new SysDict();
        update.setId(id);
        update.setDictLabel(dictLabel);
        update.setSortNo(sortNo);
        update.setStatus(status);
        UpdateWrapper<SysDict> clearWrapper = new UpdateWrapper<SysDict>();
        clearWrapper.eq("id", id);
        boolean needClear = false;
        if (req.getTagType() != null) {
            String tagType = normalizeTagType(req.getTagType());
            if (tagType == null) {
                // 显式置空走 UpdateWrapper：MyBatis-Plus 默认忽略实体里的 null 字段
                clearWrapper.set("tag_type", null);
                needClear = true;
            } else {
                update.setTagType(tagType);
            }
        }
        if (needClear) {
            sysDictMapper.update(update, clearWrapper);
        } else {
            sysDictMapper.updateById(update);
        }
        log.info("[dict] 修改字典项 id={} type={} code={} label={}", id, exist.getDictType(), exist.getDictCode(), dictLabel);
    }

    /** 删除字典项（DELETE /api/v1/dicts/{id}）：逻辑删除（@TableLogic）。 */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void delete(Long id) {
        SysDict exist = id == null ? null : sysDictMapper.selectById(id);
        if (exist == null) {
            throw new BizException(ResultCode.NOT_FOUND, "字典项不存在");
        }
        sysDictMapper.deleteById(id);
        log.info("[dict] 逻辑删除字典项 id={} type={} code={}", id, exist.getDictType(), exist.getDictCode());
    }

    // ==================== 校验辅助 ====================

    private DictItemVO toVO(SysDict dict) {
        DictItemVO vo = new DictItemVO();
        vo.setId(dict.getId());
        vo.setDictType(dict.getDictType());
        vo.setDictCode(dict.getDictCode());
        vo.setDictLabel(dict.getDictLabel());
        vo.setTagType(dict.getTagType());
        vo.setSortNo(dict.getSortNo());
        vo.setStatus(dict.getStatus());
        return vo;
    }

    /** (dictType, dictCode) 重复（含已逻辑删除行）：明确区分「已存在」与「被已删除记录占用」。 */
    private BizException conflictDictTypeCode(String dictType, String dictCode) {
        SysDict occupied = sysDictMapper.selectByTypeAndCodeIncludeDeleted(dictType, dictCode);
        if (occupied != null && occupied.getDeleted() != null && occupied.getDeleted().intValue() == 1) {
            return new BizException(ResultCode.CONFLICT,
                    "字典项已存在：dictType=" + dictType + "，dictCode=" + dictCode
                            + "（该组合被一条已逻辑删除的字典记录占用，唯一键仍生效，无法重复创建；请改用其它编码或恢复原记录）");
        }
        return new BizException(ResultCode.CONFLICT,
                "字典项已存在：dictType=" + dictType + "，dictCode=" + dictCode);
    }

    /** status 只允许 0 停用 / 1 启用。 */
    private void checkStatus(Integer status) {
        if (status == null || (status.intValue() != 0 && status.intValue() != 1)) {
            throw new BizException(ResultCode.PARAM_INVALID, "参数校验失败：status 只能为 0 或 1");
        }
    }

    private String requireText(String value, String label, int maxLength) {
        if (value == null || value.trim().isEmpty()) {
            throw new BizException(ResultCode.PARAM_INVALID, "参数校验失败：" + label + "不能为空");
        }
        String trimmed = value.trim();
        if (trimmed.length() > maxLength) {
            throw new BizException(ResultCode.PARAM_INVALID,
                    "参数校验失败：" + label + "长度不能超过 " + maxLength + " 个字符");
        }
        return trimmed;
    }

    /** tagType：空白归一为 null（列可空），超长 40001。 */
    private String normalizeTagType(String tagType) {
        if (tagType == null) {
            return null;
        }
        String trimmed = tagType.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        if (trimmed.length() > MAX_TAG_LENGTH) {
            throw new BizException(ResultCode.PARAM_INVALID,
                    "参数校验失败：标签类型长度不能超过 " + MAX_TAG_LENGTH + " 个字符");
        }
        return trimmed;
    }
}
