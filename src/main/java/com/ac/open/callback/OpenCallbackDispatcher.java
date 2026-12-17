package com.ac.open.callback;

import com.ac.common.util.JsonUtils;
import com.ac.open.entity.OpenApp;
import com.ac.open.entity.OpenCallbackLog;
import com.ac.open.mapper.OpenAppMapper;
import com.ac.open.mapper.OpenCallbackLogMapper;
import com.ac.open.security.OpenSignatureService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Component;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.RejectedExecutionException;

/**
 * 回调推送器（异步 + 失败退避）：
 * 1) 报文即 open_callback_log.payload；请求头 X-App-Key / X-Timestamp / X-Nonce / X-Sign / X-Event-Id；
 * 2) 签名算法与 /open/** 完全一致：HMAC-SHA256(app_secret, appKey + timestamp + nonce + 报文)；
 * 3) 成功口径：HTTP 200 且响应体 JSON 中 code = 0；
 * 4) 失败退避：首次失败 1 分钟、第二次 5 分钟、第三次 30 分钟，三次重试仍失败置 status=2（死信，可手工 replay）；
 * 5) 所有异常吞掉并记日志，绝不回传到审批主流程。
 */
@Component
public class OpenCallbackDispatcher {

    private static final Logger log = LoggerFactory.getLogger(OpenCallbackDispatcher.class);

    private static final int CONNECT_TIMEOUT_MS = 3000;
    private static final int READ_TIMEOUT_MS = 5000;
    private static final int MAX_RESPONSE_BODY = 2000;
    private static final int MAX_RETRY = 3;
    /** 退避分钟数：retry_count 0 → 1 分钟，1 → 5 分钟，2 → 30 分钟。 */
    private static final int[] RETRY_DELAY_MINUTES = new int[]{1, 5, 30};

    private final OpenCallbackLogMapper openCallbackLogMapper;
    private final OpenAppMapper openAppMapper;
    private final OpenSignatureService signatureService;
    private final ThreadPoolTaskExecutor executor;

    public OpenCallbackDispatcher(OpenCallbackLogMapper openCallbackLogMapper, OpenAppMapper openAppMapper,
                                  OpenSignatureService signatureService,
                                  @Qualifier("openCallbackExecutor") ThreadPoolTaskExecutor executor) {
        this.openCallbackLogMapper = openCallbackLogMapper;
        this.openAppMapper = openAppMapper;
        this.signatureService = signatureService;
        this.executor = executor;
    }

    /**
     * 异步推送一条回调日志。
     *
     * @param retryAttempt 是否由重试扫描器触发（true 表示本次是 1/5/30 分钟退避重试）
     */
    public void dispatchAsync(final Long logId, final boolean retryAttempt) {
        if (logId == null) {
            return;
        }
        try {
            executor.execute(new Runnable() {
                @Override
                public void run() {
                    try {
                        doSend(logId, retryAttempt);
                    } catch (Throwable e) {
                        log.error("[open-callback] 回调推送异常 logId={}（已隔离，不影响主流程）", logId, e);
                    }
                }
            });
        } catch (RejectedExecutionException e) {
            log.error("[open-callback] 回调线程池已满，logId={} 留待扫描器重试", logId);
        } catch (Throwable e) {
            log.error("[open-callback] 提交回调任务失败 logId={}（已隔离）", logId, e);
        }
    }

    private void doSend(Long logId, boolean retryAttempt) {
        OpenCallbackLog record = openCallbackLogMapper.selectById(logId);
        if (record == null || record.getStatus() == null || record.getStatus().intValue() != 0) {
            return;
        }
        int retryCount = record.getRetryCount() == null ? 0 : record.getRetryCount().intValue();
        OpenApp app = openAppMapper.selectByAppKey(record.getAppKey());
        LocalDateTime now = LocalDateTime.now();
        if (app == null) {
            openCallbackLogMapper.markResult(logId, 2, null, retryCount, null, "应用不存在，无法回调");
            log.error("[open-callback] 应用不存在，置死信 logId={} appKey={}", logId, record.getAppKey());
            return;
        }
        String callbackUrl = app.getCallbackUrl() == null ? "" : app.getCallbackUrl().trim();
        if (callbackUrl.isEmpty()) {
            openCallbackLogMapper.markResult(logId, 2, null, retryCount, null, "未配置 callback_url");
            log.warn("[open-callback] 未配置 callback_url，置死信 logId={} appKey={}", logId, app.getAppKey());
            return;
        }
        String payload = record.getPayload() == null ? "" : record.getPayload();
        String timestamp = String.valueOf(System.currentTimeMillis());
        String nonce = UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        String sign = signatureService.sign(app.getAppSecret(), app.getAppKey(), timestamp, nonce,
                payload.getBytes(StandardCharsets.UTF_8));
        Map<String, String> headers = new LinkedHashMap<String, String>();
        headers.put("X-App-Key", app.getAppKey());
        headers.put("X-Timestamp", timestamp);
        headers.put("X-Nonce", nonce);
        headers.put("X-Sign", sign);
        headers.put("X-Event-Id", String.valueOf(logId));
        headers.put("X-Event-Type", OpenCallbackNotifierImpl.EVENT_INSTANCE_FINISHED);
        HttpResult result = post(callbackUrl, payload, headers);
        if (result.success) {
            openCallbackLogMapper.markResult(logId, 1, null, retryCount, result.responseCode,
                    truncate(result.responseBody));
            log.info("[open-callback] 回调成功 logId={} instanceNo={} http={}", logId, record.getInstanceNo(),
                    result.responseCode);
            return;
        }
        int nextRetry = retryCount + (retryAttempt ? 1 : 0);
        if (nextRetry >= MAX_RETRY) {
            openCallbackLogMapper.markResult(logId, 2, null, nextRetry, result.responseCode,
                    truncate(result.responseBody));
            log.error("[open-callback] 重试 3 次仍失败，置死信 logId={} instanceNo={} 最后响应={}", logId,
                    record.getInstanceNo(), result.responseCode);
            return;
        }
        LocalDateTime nextRetryTime = now.plusMinutes(RETRY_DELAY_MINUTES[nextRetry]);
        openCallbackLogMapper.markResult(logId, 0, nextRetryTime, nextRetry, result.responseCode,
                truncate(result.responseBody));
        log.warn("[open-callback] 回调失败 logId={} instanceNo={} http={} err={}，{} 分钟后重试（第 {} 次）", logId,
                record.getInstanceNo(), result.responseCode, result.errorMessage,
                RETRY_DELAY_MINUTES[nextRetry], nextRetry + 1);
    }

    private HttpResult post(String url, String payload, Map<String, String> headers) {
        HttpURLConnection connection = null;
        try {
            URL target = new URL(url);
            connection = (HttpURLConnection) target.openConnection();
            connection.setRequestMethod("POST");
            connection.setConnectTimeout(CONNECT_TIMEOUT_MS);
            connection.setReadTimeout(READ_TIMEOUT_MS);
            connection.setDoOutput(true);
            connection.setRequestProperty("Content-Type", "application/json;charset=UTF-8");
            for (Map.Entry<String, String> header : headers.entrySet()) {
                connection.setRequestProperty(header.getKey(), header.getValue());
            }
            byte[] body = payload.getBytes(StandardCharsets.UTF_8);
            connection.setFixedLengthStreamingMode(body.length);
            try (OutputStream output = connection.getOutputStream()) {
                output.write(body);
                output.flush();
            }
            int code = connection.getResponseCode();
            String responseBody = code >= 400
                    ? readStream(connection.getErrorStream()) : readStream(connection.getInputStream());
            boolean success = code == 200 && bodyHasCodeZero(responseBody);
            return new HttpResult(code, responseBody, success, null);
        } catch (Exception e) {
            log.warn("[open-callback] 回调请求异常 url={}：{}", url, e.getMessage());
            return new HttpResult(null, null, false, e.getClass().getSimpleName() + ": " + e.getMessage());
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    private boolean bodyHasCodeZero(String responseBody) {
        if (responseBody == null || responseBody.trim().isEmpty()) {
            return false;
        }
        try {
            Map<String, Object> map = JsonUtils.parseMap(responseBody);
            Object code = map.get("code");
            if (code instanceof Number) {
                return ((Number) code).intValue() == 0;
            }
            return "0".equals(String.valueOf(code));
        } catch (Exception e) {
            return false;
        }
    }

    private String readStream(InputStream input) {
        if (input == null) {
            return null;
        }
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8))) {
            StringBuilder builder = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null) {
                builder.append(line);
                if (builder.length() > MAX_RESPONSE_BODY) {
                    break;
                }
            }
            return builder.toString();
        } catch (Exception e) {
            return null;
        }
    }

    private String truncate(String value) {
        if (value == null) {
            return null;
        }
        return value.length() > MAX_RESPONSE_BODY ? value.substring(0, MAX_RESPONSE_BODY) : value;
    }

    /** 单次推送结果。 */
    private static final class HttpResult {
        private final Integer responseCode;
        private final String responseBody;
        private final boolean success;
        private final String errorMessage;

        private HttpResult(Integer responseCode, String responseBody, boolean success, String errorMessage) {
            this.responseCode = responseCode;
            this.responseBody = responseBody;
            this.success = success;
            this.errorMessage = errorMessage;
        }
    }
}
