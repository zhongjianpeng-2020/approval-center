package com.ac.system.dto;

import java.io.Serializable;

/**
 * 字典项新增（POST /api/v1/dicts）与修改（PUT /api/v1/dicts/{id}）请求体：
 * {dictType, dictCode, dictLabel, sortNo, tagType, status}。
 *
 * <p>新增：dictType / dictCode / dictLabel 必填；(dictType, dictCode) 唯一（含已逻辑删除行）；
 * sortNo 缺省 0，status 缺省 1，tagType 可空。</p>
 *
 * <p>修改：dictType / dictCode 不可修改（请求体里即使带了也一律忽略）；其余字段
 * 「不传（null）= 不改」，tagType 传 "" 表示清空。</p>
 */
public class DictSaveReq implements Serializable {

    private static final long serialVersionUID = 1L;

    private String dictType;
    private String dictCode;
    private String dictLabel;
    private Integer sortNo;
    private String tagType;
    private Integer status;

    public String getDictType() {
        return dictType;
    }

    public void setDictType(String dictType) {
        this.dictType = dictType;
    }

    public String getDictCode() {
        return dictCode;
    }

    public void setDictCode(String dictCode) {
        this.dictCode = dictCode;
    }

    public String getDictLabel() {
        return dictLabel;
    }

    public void setDictLabel(String dictLabel) {
        this.dictLabel = dictLabel;
    }

    public Integer getSortNo() {
        return sortNo;
    }

    public void setSortNo(Integer sortNo) {
        this.sortNo = sortNo;
    }

    public String getTagType() {
        return tagType;
    }

    public void setTagType(String tagType) {
        this.tagType = tagType;
    }

    public Integer getStatus() {
        return status;
    }

    public void setStatus(Integer status) {
        this.status = status;
    }
}
