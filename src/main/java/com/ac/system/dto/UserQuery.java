package com.ac.system.dto;

import java.io.Serializable;

/**
 * 用户分页查询条件（PLAN 3.3 第 5 号）：pageNum / pageSize / keyword（账号/姓名/工号）/ deptId / status。
 */
public class UserQuery implements Serializable {

    private static final long serialVersionUID = 1L;

    private Long pageNum;
    private Long pageSize;
    private String keyword;
    private Long deptId;
    private Integer status;

    public Long getPageNum() {
        return pageNum;
    }

    public void setPageNum(Long pageNum) {
        this.pageNum = pageNum;
    }

    public Long getPageSize() {
        return pageSize;
    }

    public void setPageSize(Long pageSize) {
        this.pageSize = pageSize;
    }

    public String getKeyword() {
        return keyword;
    }

    public void setKeyword(String keyword) {
        this.keyword = keyword;
    }

    public Long getDeptId() {
        return deptId;
    }

    public void setDeptId(Long deptId) {
        this.deptId = deptId;
    }

    public Integer getStatus() {
        return status;
    }

    public void setStatus(Integer status) {
        this.status = status;
    }
}
