package com.ac.system.service;

import com.ac.system.dto.MenuSaveReq;
import com.ac.system.dto.MenuTreeVO;

import java.util.List;

/**
 * 菜单服务（PLAN 3.3 第 13 号 + 当前用户路由树 + 菜单维护增删改查）。
 */
public interface MenuService {

    /**
     * 全量菜单树（含按钮 F），需 system:menu:list。
     */
    List<MenuTreeVO> tree();

    /**
     * 当前登录用户的菜单树（只含目录 M 与菜单 C，按角色展开；ADMIN 全量）。
     */
    List<MenuTreeVO> routers();

    /**
     * 新增菜单（POST /api/v1/menus），返回新菜单 id。
     * menuName 必填；menuType 只能 M/C/F；parentId 为 0 或必须存在；
     * C 要求 path 必填，F 要求 perm 必填，M 的 path 可选。
     */
    Long create(MenuSaveReq req);

    /**
     * 修改菜单（PUT /api/v1/menus/{id}）：字段不传 = 不改；校验同新增，
     * 并禁止把自己挂到自己或自己的子孙下（40001）。
     */
    void update(Long id, MenuSaveReq req);

    /**
     * 逻辑删除菜单（DELETE /api/v1/menus/{id}）：有子菜单 → 40900；
     * 同时逻辑删除 sys_role_menu 中引用它的关联。
     */
    void delete(Long id);
}
