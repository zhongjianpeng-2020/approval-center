package com.ac.flow.callback.service;

import com.ac.common.web.PageResult;
import com.ac.flow.callback.dto.FlowCallbackLogVO;
import com.ac.flow.callback.dto.FlowCallbackTestReq;
import com.ac.flow.callback.dto.FlowCallbackTestResp;

/** 自定义回调节点日志接口（登录 + system:user:list）。 */
public interface FlowCallbackService {

    PageResult<FlowCallbackLogVO> page(String instanceNo, Integer status, Long pageNum, Long pageSize);

    /** 手工重放：同步立即重新请求一次，并回写 status/responseCode/responseBody/error。 */
    FlowCallbackLogVO replay(Long id);

    /** 开发/验收辅助：直接发一次请求并返回结果（不落库）。 */
    FlowCallbackTestResp test(FlowCallbackTestReq req);
}
