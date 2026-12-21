package com.ac.open.service;

import com.ac.common.web.PageResult;
import com.ac.open.dto.OpenAppCreateReq;
import com.ac.open.dto.OpenAppSecretVO;
import com.ac.open.dto.OpenAppUpdateReq;
import com.ac.open.dto.OpenAppVO;
import com.ac.open.dto.OpenCallbackLogVO;

/**
 * 开放应用管理（后台，需登录 + system:user:list）。
 */
public interface OpenAppService {

    PageResult<OpenAppVO> list(String keyword, Long pageNum, Long pageSize);

    /** 创建应用：生成 app_secret，明文只在本次响应返回。 */
    OpenAppSecretVO create(OpenAppCreateReq req);

    /** 修改应用信息：只改 appName / callbackUrl / remark，appKey 与 appSecret 不受影响。 */
    void update(Long id, OpenAppUpdateReq req);

    /** 重置密钥：新密钥明文只在本次响应返回。 */
    OpenAppSecretVO resetSecret(Long id);

    /** 停用应用（status=0），停用后 /open/** 一律 40300。 */
    void disable(Long id);

    /** 启用应用（status=1）；已是启用状态时幂等返回成功。 */
    void enable(Long id);

    PageResult<OpenCallbackLogVO> pageCallbackLogs(String appKey, Integer status, Long pageNum, Long pageSize);

    /** 手工重放：复位日志为待发并立即异步重推。 */
    void replay(Long logId);
}
