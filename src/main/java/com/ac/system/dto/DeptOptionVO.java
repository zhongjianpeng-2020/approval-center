package com.ac.system.dto;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;

import java.io.Serializable;

/**
 * 部门选择项（GET /api/v1/depts/options，登录即可读）。
 * 只返回启用（status=1）且未被逻辑删除的部门，扁平列表（前端按 parentId 自行拼层级）；
 * 按 sort_no, id 升序。id / parentId 序列化为字符串（雪花 id 超出 JS 安全整数范围），
 * 与 /depts/tree 的 DeptTreeVO 保持同一序列化口径。
 */
public class DeptOptionVO implements Serializable {

    private static final long serialVersionUID = 1L;

    @JsonSerialize(using = ToStringSerializer.class)
    private Long id;

    private String deptName;

    @JsonSerialize(using = ToStringSerializer.class)
    private Long parentId;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getDeptName() {
        return deptName;
    }

    public void setDeptName(String deptName) {
        this.deptName = deptName;
    }

    public Long getParentId() {
        return parentId;
    }

    public void setParentId(Long parentId) {
        this.parentId = parentId;
    }
}
