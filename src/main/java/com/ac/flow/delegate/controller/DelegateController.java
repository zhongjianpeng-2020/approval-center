package com.ac.flow.delegate.controller;

import com.ac.common.web.Result;
import com.ac.flow.delegate.dto.DelegateCreateReq;
import com.ac.flow.delegate.dto.DelegateVO;
import com.ac.flow.delegate.service.DelegateService;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 委托接口（需求 4.6.4）：
 * GET /api/v1/delegates、POST /api/v1/delegates、DELETE /api/v1/delegates/{id}、GET /api/v1/delegates/mine。
 * 四个接口均只要求登录（鉴权拦截器统一校验 token），不额外挂权限标识。
 */
@RestController
@RequestMapping("/api/v1/delegates")
public class DelegateController {

    private final DelegateService delegateService;

    public DelegateController(DelegateService delegateService) {
        this.delegateService = delegateService;
    }

    /** 我作为委托人的委托列表。 */
    @GetMapping
    public Result<List<DelegateVO>> list() {
        return Result.ok(delegateService.listMine());
    }

    /** 新建委托（委托人 = 当前登录人）。 */
    @PostMapping
    public Result<DelegateVO> create(@RequestBody(required = false) DelegateCreateReq req) {
        return Result.ok(delegateService.create(req));
    }

    /** 删除自己的委托（他人 → 40300）。 */
    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable("id") Long id) {
        delegateService.delete(id);
        return Result.ok();
    }

    /** 我作为受托人的生效中委托。 */
    @GetMapping("/mine")
    public Result<List<DelegateVO>> mine() {
        return Result.ok(delegateService.listActiveAsDelegate());
    }
}
