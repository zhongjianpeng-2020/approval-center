package com.ac.system.service;

import com.ac.system.dto.RoleDetailVO;
import com.ac.system.dto.RoleMenuReq;
import com.ac.system.dto.RoleOptionVO;
import com.ac.system.dto.RoleSaveReq;
import com.ac.system.dto.RoleVO;

import java.util.List;

/**
 * 角色服务（PLAN 3.3 第 12 号 + 角色管理增删改查）。
 */
public interface RoleService {

    List<RoleVO> list(Integer status);

    /**
     * 角色详情（GET /api/v1/roles/{id}）：列表字段 + menuIds（该角色已分配的 sys_menu id，字符串数组）。
     */
    RoleDetailVO detail(Long id);

    /**
     * 角色选择（登录即可读）：status=1，@TableLogic 自动排除 deleted=1，按 id 升序。
     */
    List<RoleOptionVO> options();

    /**
     * 新增角色（POST /api/v1/roles），返回新角色 id。
     * roleCode / roleName 必填；roleCode 唯一（含已逻辑删除行）；dataScope 只能 1..5；
     * status 只能 0/1；传了 menuIds 则同时写入 sys_role_menu。
     */
    Long create(RoleSaveReq req);

    /**
     * 修改角色（PUT /api/v1/roles/{id}）：字段不传 = 不改；menuIds 不传 = 不动菜单权限，
     * 传 [] = 清空菜单权限；内置角色的 roleCode 不允许修改。
     */
    void update(Long id, RoleSaveReq req);

    /**
     * 逻辑删除角色（DELETE /api/v1/roles/{id}）：内置角色禁止删除（40900）；
     * 角色下仍有未删除的 sys_user_role 关联时拒绝并说明人数（40900）；
     * 同时逻辑删除 sys_role_menu 关联。
     */
    void delete(Long id);

    /**
     * 重建角色菜单关联（PUT /api/v1/roles/{id}/menus）：menuIds 必传，[] 表示清空。
     */
    void assignMenus(Long id, RoleMenuReq req);
}
