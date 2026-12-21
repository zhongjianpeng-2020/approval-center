package com.ac.open.controller;

import com.ac.common.security.RequirePerm;
import com.ac.common.web.PageResult;
import com.ac.common.web.Result;
import com.ac.open.dto.OpenAppCreateReq;
import com.ac.open.dto.OpenAppSecretVO;
import com.ac.open.dto.OpenAppUpdateReq;
import com.ac.open.dto.OpenAppVO;
import com.ac.open.dto.OpenCallbackLogVO;
import com.ac.open.service.OpenAppService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 开放应用管理接口（登录 + system:user:list 权限，走 /api/** 的 AuthInterceptor）。
 * 契约：
 * GET    /api/v1/open-apps                    应用列表（不返回 appSecret）
 * POST   /api/v1/open-apps                    创建应用，appSecret 仅在本次响应返回
 * PUT    /api/v1/open-apps/{id}               修改应用信息（appName / callbackUrl / remark，不改 appKey、appSecret）
 * PUT    /api/v1/open-apps/{id}/secret        重置密钥，新 appSecret 仅在本次响应返回
 * POST   /api/v1/open-apps/{id}/disable       停用应用
 * POST   /api/v1/open-apps/{id}/enable        启用应用（幂等）
 * GET    /api/v1/open-apps/callback-logs      回调日志（appKey / status / pageNum / pageSize）
 * POST   /api/v1/open-apps/callback-logs/{id}/replay 手工重放
 */
@RestController
@RequestMapping("/api/v1/open-apps")
@RequirePerm("system:user:list")
public class OpenAppController {

    private final OpenAppService openAppService;

    public OpenAppController(OpenAppService openAppService) {
        this.openAppService = openAppService;
    }

    @GetMapping
    public Result<PageResult<OpenAppVO>> list(@RequestParam(value = "keyword", required = false) String keyword,
                                              @RequestParam(value = "pageNum", required = false) Long pageNum,
                                              @RequestParam(value = "pageSize", required = false) Long pageSize) {
        return Result.ok(openAppService.list(keyword, pageNum, pageSize));
    }

    @PostMapping
    public Result<OpenAppSecretVO> create(@RequestBody OpenAppCreateReq req) {
        return Result.ok(openAppService.create(req));
    }

    @PutMapping("/{id}")
    public Result<Void> update(@PathVariable("id") Long id, @RequestBody OpenAppUpdateReq req) {
        openAppService.update(id, req);
        return Result.ok();
    }

    @PutMapping("/{id}/secret")
    public Result<OpenAppSecretVO> resetSecret(@PathVariable("id") Long id) {
        return Result.ok(openAppService.resetSecret(id));
    }

    @PostMapping("/{id}/disable")
    public Result<Void> disable(@PathVariable("id") Long id) {
        openAppService.disable(id);
        return Result.ok();
    }

    @PostMapping("/{id}/enable")
    public Result<Void> enable(@PathVariable("id") Long id) {
        openAppService.enable(id);
        return Result.ok();
    }

    @GetMapping("/callback-logs")
    public Result<PageResult<OpenCallbackLogVO>> callbackLogs(
            @RequestParam(value = "appKey", required = false) String appKey,
            @RequestParam(value = "status", required = false) Integer status,
            @RequestParam(value = "pageNum", required = false) Long pageNum,
            @RequestParam(value = "pageSize", required = false) Long pageSize) {
        return Result.ok(openAppService.pageCallbackLogs(appKey, status, pageNum, pageSize));
    }

    @PostMapping("/callback-logs/{id}/replay")
    public Result<Void> replay(@PathVariable("id") Long id) {
        openAppService.replay(id);
        return Result.ok();
    }
}
