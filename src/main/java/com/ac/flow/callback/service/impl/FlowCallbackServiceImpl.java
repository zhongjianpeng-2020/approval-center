package com.ac.flow.callback.service.impl;

import com.ac.common.security.UserContext;
import com.ac.common.util.JsonUtils;
import com.ac.common.web.BizException;
import com.ac.common.web.PageResult;
import com.ac.common.util.PageUtils;
import com.ac.common.web.ResultCode;
import com.ac.flow.callback.FlowCallbackSender;
import com.ac.flow.callback.dto.FlowCallbackLogVO;
import com.ac.flow.callback.dto.FlowCallbackTestReq;
import com.ac.flow.callback.dto.FlowCallbackTestResp;
import com.ac.flow.callback.entity.FlowCallbackLog;
import com.ac.flow.callback.mapper.FlowCallbackLogMapper;
import com.ac.flow.callback.service.FlowCallbackService;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 回调节点日志服务：
 * - 分页查询按 created_time desc, id desc；
 * - 手工重放同步发送一次并回写结果：成功 status=1；失败 status=2、retry_count 归零、
 *   next_retry_time=1 分钟后，重新进入 1/5/30 分钟退避重试链（仍最多三次）；
 * - /test 直接发一次请求，不落库、不关联流程。
 */
@Service
public class FlowCallbackServiceImpl implements FlowCallbackService {

    private static final Logger log = LoggerFactory.getLogger(FlowCallbackServiceImpl.class);

    private final FlowCallbackLogMapper flowCallbackLogMapper;
    private final FlowCallbackSender sender;

    public FlowCallbackServiceImpl(FlowCallbackLogMapper flowCallbackLogMapper, FlowCallbackSender sender) {
        this.flowCallbackLogMapper = flowCallbackLogMapper;
        this.sender = sender;
    }

    @Override
    public PageResult<FlowCallbackLogVO> page(String instanceNo, Integer status, Long pageNum, Long pageSize) {
        Page<FlowCallbackLog> page = PageUtils.page(pageNum, pageSize);
        LambdaQueryWrapper<FlowCallbackLog> wrapper = new LambdaQueryWrapper<FlowCallbackLog>();
        if (instanceNo != null && !instanceNo.trim().isEmpty()) {
            wrapper.eq(FlowCallbackLog::getInstanceNo, instanceNo.trim());
        }
        if (status != null) {
            wrapper.eq(FlowCallbackLog::getStatus, status);
        }
        wrapper.orderByDesc(FlowCallbackLog::getCreatedTime).orderByDesc(FlowCallbackLog::getId);
        Page<FlowCallbackLog> result = flowCallbackLogMapper.selectPage(page, wrapper);
        List<FlowCallbackLogVO> list = new ArrayList<FlowCallbackLogVO>();
        for (FlowCallbackLog row : result.getRecords()) {
            list.add(toVO(row));
        }
        return new PageResult<FlowCallbackLogVO>(list, result.getTotal(), result.getCurrent(), result.getSize());
    }

    @Override
    public FlowCallbackLogVO replay(Long id) {
        FlowCallbackLog row = id == null ? null : flowCallbackLogMapper.selectById(id);
        if (row == null) {
            throw new BizException(ResultCode.NOT_FOUND.getCode(), "回调日志不存在或已被删除");
        }
        FlowCallbackSender.SendResult result = sender.send(row.getUrl(), row.getMethod(),
                row.getCallbackHeaders(), row.getRequestBody(), row.getTimeoutSeconds());
        LocalDateTime now = LocalDateTime.now();
        if (result.isSuccess()) {
            flowCallbackLogMapper.markSuccess(id, 0, result.getResponseCode(), result.getResponseBody());
            log.info("[flow-callback] 手工重放成功 id={} instanceNo={} http={} 操作人={}", id, row.getInstanceNo(),
                    result.getResponseCode(), UserContext.getUserId());
        } else {
            // 重放失败：重置重试计数，1 分钟后重新进入退避重试链（仍最多三次）
            flowCallbackLogMapper.markFailure(id, 0, now.plusMinutes(1), result.getResponseCode(),
                    result.getResponseBody(), result.getError());
            log.info("[flow-callback] 手工重放失败 id={} instanceNo={} http={} err={} 操作人={}", id,
                    row.getInstanceNo(), result.getResponseCode(), result.getError(), UserContext.getUserId());
        }
        FlowCallbackLog updated = flowCallbackLogMapper.selectById(id);
        return toVO(updated == null ? row : updated);
    }

    @Override
    public FlowCallbackTestResp test(FlowCallbackTestReq req) {
        if (req == null) {
            throw invalid("请求体不能为空");
        }
        String url = req.getUrl() == null ? "" : req.getUrl().trim();
        if (url.isEmpty()) {
            throw invalid("url 不能为空");
        }
        String lowerUrl = url.toLowerCase();
        if (!lowerUrl.startsWith("http://") && !lowerUrl.startsWith("https://")) {
            throw invalid("url 必须以 http:// 或 https:// 开头");
        }
        String method = FlowCallbackSender.normalizeMethod(req.getMethod());
        if (!"POST".equals(method) && !"GET".equals(method)) {
            throw invalid("method 只能是 POST 或 GET");
        }
        Integer timeoutSeconds = req.getTimeoutSeconds();
        if (timeoutSeconds != null && (timeoutSeconds.intValue() < 1 || timeoutSeconds.intValue() > 30)) {
            throw invalid("timeoutSeconds 必须在 1-30 之间");
        }
        String headersJson = null;
        Map<String, String> headers = req.getHeaders();
        if (headers != null && !headers.isEmpty()) {
            headersJson = JsonUtils.toJson(headers);
        }
        FlowCallbackSender.SendResult result = sender.send(url, method, headersJson, req.getBody(),
                timeoutSeconds);
        FlowCallbackTestResp resp = new FlowCallbackTestResp();
        resp.setSuccess(Boolean.valueOf(result.isSuccess()));
        resp.setResponseCode(result.getResponseCode());
        resp.setResponseBody(result.getResponseBody());
        resp.setError(result.getError());
        return resp;
    }

    private BizException invalid(String message) {
        return new BizException(ResultCode.PARAM_INVALID.getCode(), message);
    }

    private FlowCallbackLogVO toVO(FlowCallbackLog row) {
        FlowCallbackLogVO vo = new FlowCallbackLogVO();
        vo.setId(row.getId());
        vo.setInstanceId(row.getInstanceId());
        vo.setInstanceNo(row.getInstanceNo());
        vo.setFlowCode(row.getFlowCode());
        vo.setNodeCode(row.getNodeCode());
        vo.setNodeName(row.getNodeName());
        vo.setUrl(row.getUrl());
        vo.setMethod(row.getMethod());
        vo.setStatus(row.getStatus());
        vo.setResponseCode(row.getResponseCode());
        vo.setResponseBody(row.getResponseBody());
        vo.setError(row.getError());
        vo.setRetryCount(row.getRetryCount());
        vo.setNextRetryTime(row.getNextRetryTime());
        vo.setCreateTime(row.getCreatedTime());
        return vo;
    }
}
