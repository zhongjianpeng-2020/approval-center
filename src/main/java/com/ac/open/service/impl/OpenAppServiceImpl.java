package com.ac.open.service.impl;

import com.ac.common.security.UserContext;
import com.ac.common.util.PageUtils;
import com.ac.common.web.BizException;
import com.ac.common.web.PageResult;
import com.ac.common.web.ResultCode;
import com.ac.open.callback.OpenCallbackDispatcher;
import com.ac.open.dto.OpenAppCreateReq;
import com.ac.open.dto.OpenAppSecretVO;
import com.ac.open.dto.OpenAppUpdateReq;
import com.ac.open.dto.OpenAppVO;
import com.ac.open.dto.OpenCallbackLogVO;
import com.ac.open.entity.OpenApp;
import com.ac.open.entity.OpenCallbackLog;
import com.ac.open.mapper.OpenAppMapper;
import com.ac.open.mapper.OpenCallbackLogMapper;
import com.ac.open.service.OpenAppService;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * 开放应用管理实现。
 * 密钥策略：白盒随机 32 字节（64 位小写十六进制），只在创建 / 重置响应出现一次；
 * 列表与其它任何接口都不返回 app_secret（第三方丢了只能走重置）。
 */
@Service
public class OpenAppServiceImpl implements OpenAppService {

    private static final Logger log = LoggerFactory.getLogger(OpenAppServiceImpl.class);

    private static final Pattern APP_KEY_PATTERN = Pattern.compile("[A-Za-z0-9_.-]{4,64}");
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int SECRET_BYTES = 32;

    private final OpenAppMapper openAppMapper;
    private final OpenCallbackLogMapper openCallbackLogMapper;
    private final OpenCallbackDispatcher callbackDispatcher;

    public OpenAppServiceImpl(OpenAppMapper openAppMapper, OpenCallbackLogMapper openCallbackLogMapper,
                              OpenCallbackDispatcher callbackDispatcher) {
        this.openAppMapper = openAppMapper;
        this.openCallbackLogMapper = openCallbackLogMapper;
        this.callbackDispatcher = callbackDispatcher;
    }

    @Override
    public PageResult<OpenAppVO> list(String keyword, Long pageNum, Long pageSize) {
        Page<OpenApp> page = PageUtils.page(pageNum, pageSize);
        LambdaQueryWrapper<OpenApp> wrapper = new LambdaQueryWrapper<OpenApp>();
        if (keyword != null && !keyword.trim().isEmpty()) {
            String kw = keyword.trim();
            wrapper.like(OpenApp::getAppKey, kw).or().like(OpenApp::getAppName, kw);
        }
        wrapper.orderByDesc(OpenApp::getId);
        Page<OpenApp> result = openAppMapper.selectPage(page, wrapper);
        List<OpenAppVO> list = new ArrayList<OpenAppVO>();
        for (OpenApp app : result.getRecords()) {
            list.add(toVO(app));
        }
        return new PageResult<OpenAppVO>(list, result.getTotal(), result.getCurrent(), result.getSize());
    }

    @Override
    public OpenAppSecretVO create(OpenAppCreateReq req) {
        if (req == null) {
            throw invalid("请求体不能为空");
        }
        String appName = trim(req.getAppName());
        if (appName.isEmpty()) {
            throw invalid("appName 不能为空");
        }
        if (appName.length() > 100) {
            throw invalid("appName 长度不能超过 100");
        }
        String appKey = trim(req.getAppKey());
        if (!APP_KEY_PATTERN.matcher(appKey).matches()) {
            throw invalid("appKey 只允许字母、数字、下划线、点、短横线，长度 4-64");
        }
        String callbackUrl = trim(req.getCallbackUrl());
        if (!callbackUrl.isEmpty() && !(callbackUrl.startsWith("http://") || callbackUrl.startsWith("https://"))) {
            throw invalid("callbackUrl 必须以 http:// 或 https:// 开头");
        }
        if (callbackUrl.length() > 500) {
            throw invalid("callbackUrl 长度不能超过 500");
        }
        String remark = trim(req.getRemark());
        if (remark.length() > 255) {
            throw invalid("remark 长度不能超过 255");
        }
        if (openAppMapper.selectByAppKey(appKey) != null) {
            throw new BizException(ResultCode.CONFLICT.getCode(), "appKey 已存在：" + appKey);
        }
        OpenApp app = new OpenApp();
        app.setAppKey(appKey);
        app.setAppName(appName);
        app.setCallbackUrl(callbackUrl.isEmpty() ? null : callbackUrl);
        app.setRemark(remark.isEmpty() ? null : remark);
        app.setStatus(Integer.valueOf(1));
        String secret = newSecret();
        app.setAppSecret(secret);
        try {
            openAppMapper.insert(app);
        } catch (DuplicateKeyException e) {
            throw new BizException(ResultCode.CONFLICT.getCode(), "appKey 已存在：" + appKey);
        }
        log.info("[open-app] 创建应用 appKey={} appName={} callbackUrl={}", appKey, appName, app.getCallbackUrl());
        return toSecretVO(app);
    }

    @Override
    public void update(Long id, OpenAppUpdateReq req) {
        if (req == null) {
            throw invalid("请求体不能为空");
        }
        String appName = trim(req.getAppName());
        if (appName.isEmpty()) {
            throw invalid("appName 不能为空");
        }
        if (appName.length() > 100) {
            throw invalid("appName 长度不能超过 100");
        }
        String callbackUrl = trim(req.getCallbackUrl());
        if (!callbackUrl.isEmpty() && !(callbackUrl.startsWith("http://") || callbackUrl.startsWith("https://"))) {
            throw invalid("callbackUrl 必须以 http:// 或 https:// 开头");
        }
        if (callbackUrl.length() > 500) {
            throw invalid("callbackUrl 长度不能超过 500");
        }
        String remark = trim(req.getRemark());
        if (remark.length() > 255) {
            throw invalid("remark 长度不能超过 255");
        }
        OpenApp app = require(id);
        // 只写 appName / callbackUrl / remark：appKey、appSecret、status 一律不动；
        // 空 callbackUrl / remark 需要真正清成 NULL，LambdaUpdateWrapper 显式 set 才不会被 NOT_NULL 策略跳过。
        LambdaUpdateWrapper<OpenApp> update = new LambdaUpdateWrapper<OpenApp>();
        update.eq(OpenApp::getId, id)
                .set(OpenApp::getAppName, appName)
                .set(OpenApp::getCallbackUrl, callbackUrl.isEmpty() ? null : callbackUrl)
                .set(OpenApp::getRemark, remark.isEmpty() ? null : remark)
                .set(OpenApp::getUpdatedTime, LocalDateTime.now());
        openAppMapper.update(null, update);
        log.info("[open-app] 修改应用 appKey={} appName={} callbackUrl={}", app.getAppKey(), appName,
                callbackUrl.isEmpty() ? null : callbackUrl);
    }

    @Override
    public OpenAppSecretVO resetSecret(Long id) {
        OpenApp app = require(id);
        String secret = newSecret();
        app.setAppSecret(secret);
        openAppMapper.updateById(app);
        log.info("[open-app] 重置密钥 appKey={}（旧密钥立即失效）", app.getAppKey());
        return toSecretVO(app);
    }

    @Override
    public void disable(Long id) {
        OpenApp app = require(id);
        app.setStatus(Integer.valueOf(0));
        openAppMapper.updateById(app);
        log.info("[open-app] 停用应用 appKey={}", app.getAppKey());
    }

    @Override
    public void enable(Long id) {
        OpenApp app = require(id);
        if (Integer.valueOf(1).equals(app.getStatus())) {
            // 幂等：已启用时不再写库，直接视为成功
            return;
        }
        app.setStatus(Integer.valueOf(1));
        openAppMapper.updateById(app);
        log.info("[open-app] 启用应用 appKey={}", app.getAppKey());
    }

    @Override
    public PageResult<OpenCallbackLogVO> pageCallbackLogs(String appKey, Integer status, Long pageNum,
                                                          Long pageSize) {
        Page<OpenCallbackLog> page = PageUtils.page(pageNum, pageSize);
        LambdaQueryWrapper<OpenCallbackLog> wrapper = new LambdaQueryWrapper<OpenCallbackLog>();
        if (appKey != null && !appKey.trim().isEmpty()) {
            wrapper.eq(OpenCallbackLog::getAppKey, appKey.trim());
        }
        if (status != null) {
            wrapper.eq(OpenCallbackLog::getStatus, status);
        }
        wrapper.orderByDesc(OpenCallbackLog::getId);
        Page<OpenCallbackLog> result = openCallbackLogMapper.selectPage(page, wrapper);
        List<OpenCallbackLogVO> list = new ArrayList<OpenCallbackLogVO>();
        for (OpenCallbackLog row : result.getRecords()) {
            list.add(toLogVO(row));
        }
        return new PageResult<OpenCallbackLogVO>(list, result.getTotal(), result.getCurrent(), result.getSize());
    }

    @Override
    public void replay(Long logId) {
        if (logId == null) {
            throw invalid("回调日志 id 不能为空");
        }
        OpenCallbackLog row = openCallbackLogMapper.selectById(logId);
        if (row == null) {
            throw new BizException(ResultCode.NOT_FOUND.getCode(), "回调日志不存在或已被删除");
        }
        openCallbackLogMapper.resetForReplay(logId, LocalDateTime.now().plusMinutes(1));
        log.info("[open-app] 手工重放回调 logId={} instanceNo={} 操作人={}", logId, row.getInstanceNo(),
                UserContext.getUserId());
        callbackDispatcher.dispatchAsync(logId, false);
    }

    private OpenApp require(Long id) {
        if (id == null) {
            throw invalid("应用 id 不能为空");
        }
        OpenApp app = openAppMapper.selectById(id);
        if (app == null) {
            throw new BizException(ResultCode.NOT_FOUND.getCode(), "开放应用不存在或已被删除");
        }
        return app;
    }

    private String newSecret() {
        byte[] bytes = new byte[SECRET_BYTES];
        RANDOM.nextBytes(bytes);
        StringBuilder builder = new StringBuilder(SECRET_BYTES * 2);
        for (byte value : bytes) {
            int high = (value >> 4) & 0x0F;
            int low = value & 0x0F;
            builder.append((char) (high < 10 ? '0' + high : 'a' + high - 10));
            builder.append((char) (low < 10 ? '0' + low : 'a' + low - 10));
        }
        return builder.toString();
    }

    private OpenAppVO toVO(OpenApp app) {
        OpenAppVO vo = new OpenAppVO();
        vo.setId(app.getId());
        vo.setAppKey(app.getAppKey());
        vo.setAppName(app.getAppName());
        vo.setCallbackUrl(app.getCallbackUrl());
        vo.setStatus(app.getStatus());
        vo.setRemark(app.getRemark());
        vo.setCreatedTime(app.getCreatedTime());
        vo.setUpdatedTime(app.getUpdatedTime());
        return vo;
    }

    private OpenAppSecretVO toSecretVO(OpenApp app) {
        OpenAppSecretVO vo = new OpenAppSecretVO();
        vo.setId(app.getId());
        vo.setAppKey(app.getAppKey());
        vo.setAppName(app.getAppName());
        vo.setAppSecret(app.getAppSecret());
        return vo;
    }

    private OpenCallbackLogVO toLogVO(OpenCallbackLog row) {
        OpenCallbackLogVO vo = new OpenCallbackLogVO();
        vo.setId(row.getId());
        vo.setAppKey(row.getAppKey());
        vo.setEventType(row.getEventType());
        vo.setInstanceNo(row.getInstanceNo());
        vo.setPayload(row.getPayload());
        vo.setResponseCode(row.getResponseCode());
        vo.setResponseBody(row.getResponseBody());
        vo.setRetryCount(row.getRetryCount());
        vo.setStatus(row.getStatus());
        vo.setNextRetryTime(row.getNextRetryTime());
        vo.setCreatedTime(row.getCreatedTime());
        vo.setUpdatedTime(row.getUpdatedTime());
        return vo;
    }

    private String trim(String value) {
        return value == null ? "" : value.trim();
    }

    private BizException invalid(String detail) {
        return new BizException(ResultCode.PARAM_INVALID.getCode(), "参数校验失败：" + detail);
    }
}
