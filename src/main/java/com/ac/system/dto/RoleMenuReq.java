package com.ac.system.dto;

import java.io.Serializable;
import java.util.List;

/**
 * 角色菜单重分配请求体（PUT /api/v1/roles/{id}/menus）：{menuIds: ["<menuId>", ...]}。
 * menuIds 必传；传 [] 表示清空该角色的全部菜单权限。
 */
public class RoleMenuReq implements Serializable {

    private static final long serialVersionUID = 1L;

    private List<Long> menuIds;

    public List<Long> getMenuIds() {
        return menuIds;
    }

    public void setMenuIds(List<Long> menuIds) {
        this.menuIds = menuIds;
    }
}
