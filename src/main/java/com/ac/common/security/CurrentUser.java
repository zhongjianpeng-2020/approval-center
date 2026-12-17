package com.ac.common.security;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;

/**
 * 当前登录用户（UserContext 的载荷）：id、账号、姓名、部门、角色编码、权限标识。
 * admin（role_code=ADMIN）的 perms 为单个 "*" 通配（PLAN 3.1 第 11 条）。
 */
public class CurrentUser implements Serializable {

    private static final long serialVersionUID = 1L;

    private Long id;
    private String username;
    private String realName;
    private Long deptId;
    private String deptName;
    private List<String> roles = new ArrayList<String>();
    private List<String> perms = new ArrayList<String>();

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getUsername() {
        return username;
    }

    public void setUsername(String username) {
        this.username = username;
    }

    public String getRealName() {
        return realName;
    }

    public void setRealName(String realName) {
        this.realName = realName;
    }

    public Long getDeptId() {
        return deptId;
    }

    public void setDeptId(Long deptId) {
        this.deptId = deptId;
    }

    public String getDeptName() {
        return deptName;
    }

    public void setDeptName(String deptName) {
        this.deptName = deptName;
    }

    public List<String> getRoles() {
        return roles;
    }

    public void setRoles(List<String> roles) {
        this.roles = roles;
    }

    public List<String> getPerms() {
        return perms;
    }

    public void setPerms(List<String> perms) {
        this.perms = perms;
    }

    /**
     * 是否拥有某权限标识；"*" 为超管通配，直接放行。
     */
    public boolean hasPerm(String perm) {
        if (perm == null || perm.isEmpty()) {
            return true;
        }
        if (perms == null) {
            return false;
        }
        if (perms.contains("*")) {
            return true;
        }
        return perms.contains(perm);
    }
}
