package com.ac.system.dto;

import com.fasterxml.jackson.annotation.JsonIgnore;

import java.io.Serializable;

/**
 * 部门新增（POST /api/v1/depts）与修改（PUT /api/v1/depts/{id}）请求体，两者共用同一结构：
 * {deptName, deptCode, parentId, leaderId, sortNo, status, remark}。
 *
 * <p>PUT 采取「字段不出现=不改」的部分更新语义，因此对可清空字段（leaderId / sortNo / status / remark）
 * 额外记录「该字段是否出现在请求体里」（present 标记）：出现且为 null 表示清空/恢复默认，
 * 未出现表示保持原值。parentId 例外：契约明确「允许不传=不改」，且 null 不是合法层级值，
 * 一律按「不改」处理。</p>
 */
public class DeptSaveReq implements Serializable {

    private static final long serialVersionUID = 1L;

    private String deptName;
    private String deptCode;
    private Long parentId;
    private Long leaderId;
    private Integer sortNo;
    private Integer status;
    private String remark;

    /** 请求体中是否出现 leaderId（session 内不变，反序列化时由 setter 置位）。 */
    @JsonIgnore
    private boolean leaderIdPresent;
    @JsonIgnore
    private boolean sortNoPresent;
    @JsonIgnore
    private boolean statusPresent;
    @JsonIgnore
    private boolean remarkPresent;

    public String getDeptName() {
        return deptName;
    }

    public void setDeptName(String deptName) {
        this.deptName = deptName;
    }

    public String getDeptCode() {
        return deptCode;
    }

    public void setDeptCode(String deptCode) {
        this.deptCode = deptCode;
    }

    public Long getParentId() {
        return parentId;
    }

    public void setParentId(Long parentId) {
        this.parentId = parentId;
    }

    public Long getLeaderId() {
        return leaderId;
    }

    public void setLeaderId(Long leaderId) {
        this.leaderId = leaderId;
        this.leaderIdPresent = true;
    }

    public Integer getSortNo() {
        return sortNo;
    }

    public void setSortNo(Integer sortNo) {
        this.sortNo = sortNo;
        this.sortNoPresent = true;
    }

    public Integer getStatus() {
        return status;
    }

    public void setStatus(Integer status) {
        this.status = status;
        this.statusPresent = true;
    }

    public String getRemark() {
        return remark;
    }

    public void setRemark(String remark) {
        this.remark = remark;
        this.remarkPresent = true;
    }

    @JsonIgnore
    public boolean isLeaderIdPresent() {
        return leaderIdPresent;
    }

    @JsonIgnore
    public boolean isSortNoPresent() {
        return sortNoPresent;
    }

    @JsonIgnore
    public boolean isStatusPresent() {
        return statusPresent;
    }

    @JsonIgnore
    public boolean isRemarkPresent() {
        return remarkPresent;
    }
}
