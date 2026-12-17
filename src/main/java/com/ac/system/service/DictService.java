package com.ac.system.service;

import com.ac.system.dto.DictItemVO;
import com.ac.system.dto.DictSaveReq;
import com.ac.system.dto.DictTypeVO;

import java.util.List;

/**
 * 字典服务（PLAN 3.3 第 14 号 + 字典管理增删改查）。
 */
public interface DictService {

    /**
     * 按 dictType 取字典项：默认只返回启用项（status=1，保持既有语义）；
     * all=true 返回全部未删除项（含停用，供字典管理页回显）；status=0/1 按状态过滤。
     */
    List<DictItemVO> listByType(String dictType, Integer status, Boolean all);

    /** 字典类型汇总：按 dictType 分组计数，仅未逻辑删除。 */
    List<DictTypeVO> listTypes();

    /**
     * 新增字典项（POST /api/v1/dicts），返回新字典项 id。
     * dictType / dictCode / dictLabel 必填；(dictType, dictCode) 唯一（含已逻辑删除行，重复 40900）。
     */
    Long create(DictSaveReq req);

    /**
     * 修改字典项（PUT /api/v1/dicts/{id}）：dictType / dictCode 不可修改（忽略）；
     * 其余字段不传 = 不改；tagType 传 "" = 清空。
     */
    void update(Long id, DictSaveReq req);

    /** 逻辑删除字典项（DELETE /api/v1/dicts/{id}）。 */
    void delete(Long id);
}
