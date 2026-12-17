package com.ac.system.dto;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;

import java.util.ArrayList;
import java.util.List;

/**
 * 角色详情（GET /api/v1/roles/{id}）：在列表字段（id, roleCode, roleName, dataScope, sortNo,
 * status, remark, createdTime）基础上增加 menuIds（该角色已分配且未删除的 sys_menu id 数组）
 * 与 deptIds（dataScope=5 自定义数据范围时该角色已选且未删除的 sys_dept id 数组），
 * 每个元素序列化为字符串，与其它 VO 的 Long 标注口径一致。
 */
public class RoleDetailVO extends RoleVO {

    private static final long serialVersionUID = 1L;

    @JsonSerialize(contentUsing = ToStringSerializer.class)
    private List<Long> menuIds = new ArrayList<Long>();

    /** 自定义数据范围部门 id（仅 dataScope=5 有值；其它范围返回 []）。 */
    @JsonSerialize(contentUsing = ToStringSerializer.class)
    private List<Long> deptIds = new ArrayList<Long>();

    public List<Long> getMenuIds() {
        return menuIds;
    }

    public void setMenuIds(List<Long> menuIds) {
        this.menuIds = menuIds;
    }

    public List<Long> getDeptIds() {
        return deptIds;
    }

    public void setDeptIds(List<Long> deptIds) {
        this.deptIds = deptIds;
    }
}
