package com.ac.system.controller;

import com.ac.common.security.RequirePerm;
import com.ac.common.web.PageResult;
import com.ac.common.web.Result;
import com.ac.system.dto.IdResp;
import com.ac.system.dto.ResetPasswordReq;
import com.ac.system.dto.UserOptionVO;
import com.ac.system.dto.UserQuery;
import com.ac.system.dto.UserSaveReq;
import com.ac.system.dto.UserVO;
import com.ac.system.service.UserService;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;


/**
 * 用户管理（PLAN 3.3 第 5-10 号）。权限标识逐个方法标注，admin 的 "*" 通配放行。
 */
@RestController
@RequestMapping("/api/v1/users")
public class UserController {

    private final UserService userService;

    public UserController(UserService userService) {
        this.userService = userService;
    }

    /**
     * 人员选择（转办 / 加签弹窗的选人下拉）：**只要求登录，不带 @RequirePerm**。
     * 普通员工（审批人）没有 system:user:list，走 /api/v1/users 会 40300，无法选人；
     * 该接口只暴露 id / realName / username / deptName，不返回口令、角色等管理字段。
     * 注意：字面量路径 /options 优先于 /{id} 模板匹配，不会与详情接口冲突。
     */
    @GetMapping("/options")
    public Result<List<UserOptionVO>> options(@RequestParam(value = "keyword", required = false) String keyword,
                                              @RequestParam(value = "limit", required = false) Integer limit) {
        return Result.ok(userService.options(keyword, limit));
    }

    @GetMapping
    @RequirePerm("system:user:list")
    public Result<PageResult<UserVO>> page(@ModelAttribute UserQuery query) {
        return Result.ok(userService.page(query));
    }

    @GetMapping("/{id}")
    @RequirePerm("system:user:list")
    public Result<UserVO> detail(@PathVariable("id") Long id) {
        return Result.ok(userService.detail(id));
    }

    @PostMapping
    @RequirePerm("system:user:add")
    public Result<IdResp> create(@RequestBody UserSaveReq req) {
        return Result.ok(new IdResp(userService.create(req)));
    }

    @PutMapping("/{id}")
    @RequirePerm("system:user:edit")
    public Result<Void> update(@PathVariable("id") Long id, @RequestBody UserSaveReq req) {
        userService.update(id, req);
        return Result.ok();
    }

    @DeleteMapping("/{id}")
    @RequirePerm("system:user:remove")
    public Result<Void> delete(@PathVariable("id") Long id) {
        userService.delete(id);
        return Result.ok();
    }

    @PostMapping("/{id}/reset-password")
    @RequirePerm("system:user:edit")
    public Result<Void> resetPassword(@PathVariable("id") Long id, @RequestBody ResetPasswordReq req) {
        userService.resetPassword(id, req == null ? null : req.getNewPassword());
        return Result.ok();
    }
}
