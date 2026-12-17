package com.ac.system.controller;

import com.ac.common.security.RequirePerm;
import com.ac.common.web.Result;
import com.ac.system.dto.DeptOptionVO;
import com.ac.system.dto.DeptSaveReq;
import com.ac.system.dto.DeptTreeVO;
import com.ac.system.dto.IdResp;
import com.ac.system.service.DeptService;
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
 * 部门树 + 部门维护（PLAN 3.3 第 11 号）。
 */
@RestController
@RequestMapping("/api/v1/depts")
public class DeptController {

    private final DeptService deptService;

    public DeptController(DeptService deptService) {
        this.deptService = deptService;
    }

    @GetMapping("/tree")
    @RequirePerm("system:dept:list")
    public Result<List<DeptTreeVO>> tree(@RequestParam(value = "status", required = false) Integer status) {
        return Result.ok(deptService.tree(status));
    }

    /**
     * 部门选择（发起审批页的「部门」控件）：**只要求登录，不带 @RequirePerm**。
     * 普通员工（审批人）没有 system:dept:list，走 /depts/tree 会 40300，部门只能手工输入；
     * 该接口只暴露 id / deptName / parentId（扁平，前端自行拼层级），不返回 leader 等管理字段。
     * 注意：字面量路径 /options 优先于其它模板匹配，不会与 tree 冲突。
     */
    @GetMapping("/options")
    public Result<List<DeptOptionVO>> options() {
        return Result.ok(deptService.options());
    }

    /**
     * 新增部门：权限标识 system:dept:edit（admin 的 "*" 通配放行）。
     * 返回 data:{id（字符串）}，雪花 id 经 IdResp 的 ToStringSerializer 序列化，避免前端精度丢失。
     */
    @PostMapping
    @RequirePerm("system:dept:edit")
    public Result<IdResp> create(@RequestBody DeptSaveReq req) {
        return Result.ok(new IdResp(deptService.create(req)));
    }

    /**
     * 编辑部门：权限标识 system:dept:edit。部分更新语义，parentId 不传 = 不改；成功 data 为 null。
     */
    @PutMapping("/{id}")
    @RequirePerm("system:dept:edit")
    public Result<Void> update(@PathVariable("id") Long id, @RequestBody DeptSaveReq req) {
        deptService.update(id, req);
        return Result.ok();
    }

    /**
     * 删除部门：权限标识 system:dept:edit。逻辑删除；有子部门或在职用户时返回 40900 并说明原因。
     */
    @DeleteMapping("/{id}")
    @RequirePerm("system:dept:edit")
    public Result<Void> delete(@PathVariable("id") Long id) {
        deptService.delete(id);
        return Result.ok();
    }
}
