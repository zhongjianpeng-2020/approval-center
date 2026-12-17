package com.ac.flow.callback.controller;

import com.ac.common.security.RequirePerm;
import com.ac.common.web.PageResult;
import com.ac.common.web.Result;
import com.ac.flow.callback.dto.FlowCallbackLogVO;
import com.ac.flow.callback.dto.FlowCallbackTestReq;
import com.ac.flow.callback.dto.FlowCallbackTestResp;
import com.ac.flow.callback.service.FlowCallbackService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 自定义回调节点日志接口（登录 + system:user:list，走 /api/** 的 AuthInterceptor）：
 * GET  /api/v1/callbacks                 分页查询（instanceNo / status / pageNum / pageSize）
 * POST /api/v1/callbacks/{id}/replay     手工重放（同步发送一次并返回最新记录）
 * POST /api/v1/callbacks/test            开发/验收辅助：直接发一次请求并返回结果（不落库）
 */
@RestController
@RequestMapping("/api/v1/callbacks")
@RequirePerm("system:user:list")
public class FlowCallbackController {

    private final FlowCallbackService flowCallbackService;

    public FlowCallbackController(FlowCallbackService flowCallbackService) {
        this.flowCallbackService = flowCallbackService;
    }

    @GetMapping
    public Result<PageResult<FlowCallbackLogVO>> list(
            @RequestParam(value = "instanceNo", required = false) String instanceNo,
            @RequestParam(value = "status", required = false) Integer status,
            @RequestParam(value = "pageNum", required = false) Long pageNum,
            @RequestParam(value = "pageSize", required = false) Long pageSize) {
        return Result.ok(flowCallbackService.page(instanceNo, status, pageNum, pageSize));
    }

    @PostMapping("/{id}/replay")
    public Result<FlowCallbackLogVO> replay(@PathVariable("id") Long id) {
        return Result.ok(flowCallbackService.replay(id));
    }

    @PostMapping("/test")
    public Result<FlowCallbackTestResp> test(@RequestBody FlowCallbackTestReq req) {
        return Result.ok(flowCallbackService.test(req));
    }
}
