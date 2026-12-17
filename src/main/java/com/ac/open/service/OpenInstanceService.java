package com.ac.open.service;

import com.ac.open.dto.OpenInstanceCreateReq;
import com.ac.open.dto.OpenInstanceCreateResp;
import com.ac.open.dto.OpenInstanceDetailVO;

/**
 * 开放接口实例服务（appKey 从 OpenAppContext 取，调用前签名已校验）。
 */
public interface OpenInstanceService {

    /** 发起审批（幂等：同 app + 同 idempotencyKey 返回首次结果）。 */
    OpenInstanceCreateResp create(OpenInstanceCreateReq req);

    /** 查询实例（仅允许查询本应用发起的实例）。 */
    OpenInstanceDetailVO detail(String instanceNo);
}
