package com.ac.open.controller;

import com.ac.common.web.BizException;
import com.ac.common.web.Result;
import com.ac.common.web.ResultCode;
import com.ac.open.dto.OpenInstanceCreateReq;
import com.ac.open.dto.OpenInstanceCreateResp;
import com.ac.open.dto.OpenInstanceDetailVO;
import com.ac.open.dto.OpenPingVO;
import com.ac.open.entity.OpenApp;
import com.ac.open.security.OpenAppContext;
import com.ac.open.security.OpenAuthInterceptor;
import com.ac.open.service.OpenInstanceService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import javax.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.time.LocalDateTime;

/**
 * 开放接口（/open/v1/**，全部经 OpenAuthInterceptor 签名鉴权）。
 * 1) GET  /open/v1/ping                  签名校验通过后返回 {appKey, serverTime}
 * 2) POST /open/v1/instances              发起审批（必须带 idempotencyKey，幂等）
 * 3) GET  /open/v1/instances/{instanceNo} 查询审批单（仅限本应用发起）
 *
 * <p>请求体已由拦截器读取并缓存，故这里不用 @RequestBody，改为从 request attribute 取原始字节自行解析，
 * 保证「签名用原始字节」与「业务反序列化」读取的是同一份内容。</p>
 */
@RestController
@RequestMapping("/open/v1")
public class OpenController {

    private final OpenInstanceService openInstanceService;
    private final ObjectMapper objectMapper;

    public OpenController(OpenInstanceService openInstanceService, ObjectMapper objectMapper) {
        this.openInstanceService = openInstanceService;
        this.objectMapper = objectMapper;
    }

    @GetMapping("/ping")
    public Result<OpenPingVO> ping() {
        OpenApp app = OpenAppContext.get();
        if (app == null) {
            throw new BizException(ResultCode.UNAUTHORIZED);
        }
        return Result.ok(new OpenPingVO(app.getAppKey(), LocalDateTime.now()));
    }

    @PostMapping("/instances")
    public Result<OpenInstanceCreateResp> create(HttpServletRequest request) {
        return Result.ok(openInstanceService.create(parseBody(request)));
    }

    @GetMapping("/instances/{instanceNo}")
    public Result<OpenInstanceDetailVO> detail(@PathVariable("instanceNo") String instanceNo) {
        return Result.ok(openInstanceService.detail(instanceNo));
    }

    private OpenInstanceCreateReq parseBody(HttpServletRequest request) {
        Object attribute = request.getAttribute(OpenAuthInterceptor.BODY_ATTRIBUTE);
        byte[] body = attribute instanceof byte[] ? (byte[]) attribute : new byte[0];
        if (body.length == 0) {
            throw new BizException(ResultCode.PARAM_INVALID.getCode(), "参数校验失败：请求体不能为空");
        }
        try {
            return objectMapper.readValue(body, OpenInstanceCreateReq.class);
        } catch (IOException e) {
            throw new BizException(ResultCode.PARAM_INVALID.getCode(), "参数校验失败：请求体不是合法 JSON");
        }
    }
}
