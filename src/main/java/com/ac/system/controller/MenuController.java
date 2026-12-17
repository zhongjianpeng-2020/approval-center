package com.ac.system.controller;

import com.ac.common.security.RequirePerm;
import com.ac.common.web.Result;
import com.ac.system.dto.IdResp;
import com.ac.system.dto.MenuSaveReq;
import com.ac.system.dto.MenuTreeVO;
import com.ac.system.service.MenuService;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 菜单接口（PLAN 3.3 第 13 号 + BE-03 要求的当前用户路由树 + 菜单维护）。
 * /menus/tree 需 system:menu:list；/menus/routers 仅需登录（前端布局按当前用户菜单渲染）；
 * 新增 / 修改 / 删除需 system:menu:edit。
 */
@RestController
@RequestMapping("/api/v1/menus")
public class MenuController {

    private final MenuService menuService;

    public MenuController(MenuService menuService) {
        this.menuService = menuService;
    }

    @GetMapping("/tree")
    @RequirePerm("system:menu:list")
    public Result<List<MenuTreeVO>> tree() {
        return Result.ok(menuService.tree());
    }

    @GetMapping("/routers")
    public Result<List<MenuTreeVO>> routers() {
        return Result.ok(menuService.routers());
    }

    /**
     * 新增菜单：权限 system:menu:edit。返回 data:{id（字符串）}。
     */
    @PostMapping
    @RequirePerm("system:menu:edit")
    public Result<IdResp> create(@RequestBody MenuSaveReq req) {
        return Result.ok(new IdResp(menuService.create(req)));
    }

    /**
     * 修改菜单：权限 system:menu:edit。部分更新语义，成功 data=null；挂到自己或子孙下返回 40001。
     */
    @PutMapping("/{id}")
    @RequirePerm("system:menu:edit")
    public Result<Void> update(@PathVariable("id") Long id, @RequestBody MenuSaveReq req) {
        menuService.update(id, req);
        return Result.ok();
    }

    /**
     * 删除菜单：权限 system:menu:edit。逻辑删除；有子菜单返回 40900；同时清理 sys_role_menu 关联。
     */
    @DeleteMapping("/{id}")
    @RequirePerm("system:menu:edit")
    public Result<Void> delete(@PathVariable("id") Long id) {
        menuService.delete(id);
        return Result.ok();
    }
}
