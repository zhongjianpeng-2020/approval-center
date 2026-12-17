package com.ac.system.controller;

import com.ac.common.security.RequirePerm;
import com.ac.common.web.Result;
import com.ac.system.dto.IdResp;
import com.ac.system.dto.RoleDetailVO;
import com.ac.system.dto.RoleMenuReq;
import com.ac.system.dto.RoleOptionVO;
import com.ac.system.dto.RoleSaveReq;
import com.ac.system.dto.RoleVO;
import com.ac.system.service.RoleService;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 角色管理（PLAN 3.3 第 12 号）：列表 / 详情 / 新增 / 修改 / 删除 / 重新分配菜单权限。
 * 管理接口统一要求角色权限标识；/options 仅要求登录（保持不变）。
 */
@RestController
@RequestMapping("/api/v1/roles")
public class RoleController {

    private final RoleService roleService;

    public RoleController(RoleService roleService) {
        this.roleService = roleService;
    }

    @GetMapping
    @RequirePerm("system:role:list")
    public Result<List<RoleVO>> list(@RequestParam(value = "status", required = false) Integer status) {
        return Result.ok(roleService.list(status));
    }

    /**
     * 角色详情：权限 system:role:list；含 menuIds（该角色已分配的 sys_menu id 字符串数组）。
     */
    @GetMapping("/{id}")
    @RequirePerm("system:role:list")
    public Result<RoleDetailVO> detail(@PathVariable("id") Long id) {
        return Result.ok(roleService.detail(id));
    }

    /**
     * 角色选择（流程设计器「指定角色（ROLE）」的规则值下拉）：**只要求登录，不带 @RequirePerm**。
     * 流程管理员 / 普通员工没有 system:role:list，走 /api/v1/roles 会 40300；
     * 该接口只暴露 id / roleCode / roleName，规则值直接填 roleCode（如 EMPLOYEE）。
     * 注意：字面量路径 /options 优先于其它模板匹配，不会与列表接口冲突。
     */
    @GetMapping("/options")
    public Result<List<RoleOptionVO>> options() {
        return Result.ok(roleService.options());
    }

    /**
     * 新增角色：权限 system:role:edit。返回 data:{id（字符串）}。
     */
    @PostMapping
    @RequirePerm("system:role:edit")
    public Result<IdResp> create(@RequestBody RoleSaveReq req) {
        return Result.ok(new IdResp(roleService.create(req)));
    }

    /**
     * 修改角色：权限 system:role:edit。部分更新语义，menuIds 不传 = 不改菜单权限；成功 data=null。
     */
    @PutMapping("/{id}")
    @RequirePerm("system:role:edit")
    public Result<Void> update(@PathVariable("id") Long id, @RequestBody RoleSaveReq req) {
        roleService.update(id, req);
        return Result.ok();
    }

    /**
     * 删除角色：权限 system:role:edit。逻辑删除；内置角色 / 仍有用户时返回 40900 并说明原因。
     */
    @DeleteMapping("/{id}")
    @RequirePerm("system:role:edit")
    public Result<Void> delete(@PathVariable("id") Long id) {
        roleService.delete(id);
        return Result.ok();
    }

    /**
     * 重新分配角色的菜单权限：权限 system:role:edit。body {menuIds:["<menuId>", ...]}，[] 表示清空。
     */
    @PutMapping("/{id}/menus")
    @RequirePerm("system:role:edit")
    public Result<Void> assignMenus(@PathVariable("id") Long id, @RequestBody RoleMenuReq req) {
        roleService.assignMenus(id, req);
        return Result.ok();
    }
}
