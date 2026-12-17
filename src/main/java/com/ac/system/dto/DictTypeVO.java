package com.ac.system.dto;

import java.io.Serializable;

/**
 * 字典类型汇总项（GET /api/v1/dicts/types）：{dictType, count}，只统计未逻辑删除的字典项。
 */
public class DictTypeVO implements Serializable {

    private static final long serialVersionUID = 1L;

    private String dictType;
    private Long count;

    public String getDictType() {
        return dictType;
    }

    public void setDictType(String dictType) {
        this.dictType = dictType;
    }

    public Long getCount() {
        return count;
    }

    public void setCount(Long count) {
        this.count = count;
    }
}
