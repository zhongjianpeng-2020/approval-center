package com.ac.system.dto;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;

import java.io.Serializable;

/**
 * 角色选择项（GET /api/v1/roles/options，登录即可读）。
 * 只返回 status=1 且未被逻辑删除的角色，按 id 升序；roleCode 供流程设计器的「指定角色（ROLE）」
 * 规则值直接落库（规则值存角色编码而非 id），roleName 供下拉展示。
 * id 序列化为字符串（雪花 id 超出 JS 安全整数范围），与其它 VO 逐字段标注口径一致。
 */
public class RoleOptionVO implements Serializable {

    private static final long serialVersionUID = 1L;

    @JsonSerialize(using = ToStringSerializer.class)
    private Long id;

    private String roleCode;
    private String roleName;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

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
}
