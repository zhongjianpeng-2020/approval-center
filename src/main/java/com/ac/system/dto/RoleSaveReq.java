package com.ac.system.dto;

import java.io.Serializable;
import java.util.List;

/**
 * 角色新增（POST /api/v1/roles）与修改（PUT /api/v1/roles/{id}）请求体：
 * {roleCode, roleName, dataScope, sortNo, status, remark, menuIds?, deptIds?}。
 *
 * <p>新增：roleCode / roleName 必填；dataScope 缺省 4；status 缺省 1；sortNo 缺省 0；
 * 传了 menuIds 则同时写入 sys_role_menu。</p>
 *
 * <p>修改采用「字段不传（null）= 不改」的部分更新语义：
 * roleCode / roleName / dataScope / sortNo / status 为 null 保持原值；
 * remark 传 "" 或空白表示清空备注；menuIds 为 null 表示不动菜单权限，
 * 传 [] 表示清空全部菜单权限。</p>
 *
 * <p>deptIds（需求 9.2，自定义数据范围）：仅 dataScope=5 时有效，保存时同步写 sys_role_dept；
 * dataScope!=5 时忽略该字段并清空该角色的 sys_role_dept。dataScope=5 时 deptIds 允许为空
 * （等于该角色除本人外什么都看不到）。修改时 deptIds 为 null 表示不动部门范围（除非 dataScope 改成非 5，会强制清空）。</p>
 */
public class RoleSaveReq implements Serializable {

    private static final long serialVersionUID = 1L;

    private String roleCode;
    private String roleName;
    private Integer dataScope;
    private Integer sortNo;
    private Integer status;
    private String remark;
    private List<Long> menuIds;
    private List<Long> deptIds;

    public String getRoleCode() {
        return roleCode;
    }

    public void setRoleCode(String roleCode) {
        this.roleCode = roleCode;
    }

    public String getRoleName() {
        return roleName;
    }

    public void setRoleName(String roleName) {
        this.roleName = roleName;
    }

    public Integer getDataScope() {
        return dataScope;
    }

    public void setDataScope(Integer dataScope) {
        this.dataScope = dataScope;
    }

    public Integer getSortNo() {
        return sortNo;
    }

    public void setSortNo(Integer sortNo) {
        this.sortNo = sortNo;
    }

    public Integer getStatus() {
        return status;
    }

    public void setStatus(Integer status) {
        this.status = status;
    }

    public String getRemark() {
        return remark;
    }

    public void setRemark(String remark) {
        this.remark = remark;
    }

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
