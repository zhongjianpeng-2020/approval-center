package com.ac.flow.callback;

import com.ac.common.util.JsonUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 回调节点 HTTP 发送器（单次请求，同步阻塞调用方线程，由调用方决定是否异步/是否在事务内）：
 * - 方法：POST（默认）或 GET；GET 忽略请求体；
 * - 超时：连接超时与读取超时都取节点 callbackTimeoutSeconds（1-30，默认 5 秒）；
 * - 成功口径：HTTP 2xx；非 2xx、超时、连接异常一律失败并记录 error（截断 500 字符）；
 * - 响应体截断 2000 字符；不跟随重定向（3xx 视为非 2xx 失败）；
 * - 任何异常都在内部捕获并转成失败结果，不向调用方抛出。
 */
@Component
public class FlowCallbackSender {

    private static final Logger log = LoggerFactory.getLogger(FlowCallbackSender.class);

    public static final int DEFAULT_TIMEOUT_SECONDS = 5;
    public static final int MAX_RESPONSE_BODY = 2000;
    public static final int MAX_ERROR = 500;
    private static final int READ_CAP_CHARS = 4096;

    /** 单次请求结果。 */
    public static final class SendResult {
        private final boolean success;
        private final Integer responseCode;
        private final String responseBody;
        private final String error;

        public SendResult(boolean success, Integer responseCode, String responseBody, String error) {
            this.success = success;
            this.responseCode = responseCode;
            this.responseBody = responseBody;
            this.error = error;
        }

        public boolean isSuccess() {
            return success;
        }

        public Integer getResponseCode() {
            return responseCode;
        }

        public String getResponseBody() {
            return responseBody;
        }

        public String getError() {
            return error;
        }
    }

    public SendResult send(String url, String method, String headersJson, String body,
                           Integer timeoutSeconds) {
        String httpMethod = normalizeMethod(method);
        int timeoutMs = normalizeTimeoutSeconds(timeoutSeconds) * 1000;
        HttpURLConnection connection = null;
        try {
            URL target = new URL(url.trim());
            connection = (HttpURLConnection) target.openConnection();
            connection.setRequestMethod(httpMethod);
            connection.setConnectTimeout(timeoutMs);
            connection.setReadTimeout(timeoutMs);
            connection.setInstanceFollowRedirects(false);
            connection.setUseCaches(false);
            Map<String, String> headers = parseHeaders(headersJson);
            if ("POST".equals(httpMethod)) {
                connection.setDoOutput(true);
                // 默认 Content-Type 先设置，节点配置的同名请求头可覆盖它
                connection.setRequestProperty("Content-Type", "application/json;charset=UTF-8");
            }
            for (Map.Entry<String, String> header : headers.entrySet()) {
                connection.setRequestProperty(header.getKey(), header.getValue());
            }
            byte[] payload = "POST".equals(httpMethod)
                    ? (body == null ? new byte[0] : body.getBytes(StandardCharsets.UTF_8)) : null;
            if (payload != null) {
                connection.setFixedLengthStreamingMode(payload.length);
            }
            connection.connect();
            if (payload != null) {
                try (OutputStream output = connection.getOutputStream()) {
                    output.write(payload);
                    output.flush();
                }
            }
            int code = connection.getResponseCode();
            String responseBody = code >= 400
                    ? readStream(connection.getErrorStream()) : readStream(connection.getInputStream());
            if (code >= 200 && code < 300) {
                return new SendResult(true, Integer.valueOf(code), truncate(responseBody, MAX_RESPONSE_BODY), null);
            }
            return new SendResult(false, Integer.valueOf(code), truncate(responseBody, MAX_RESPONSE_BODY),
                    "HTTP " + code);
        } catch (Exception e) {
            String error = truncate(e.getClass().getSimpleName() + ": " + e.getMessage(), MAX_ERROR);
            log.warn("[flow-callback] 回调请求异常 url={} method={}：{}", url, httpMethod, error);
            return new SendResult(false, null, null, error);
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    public static String normalizeMethod(String method) {
        if (method == null || method.trim().isEmpty()) {
            return "POST";
        }
        return method.trim().toUpperCase();
    }

    public static int normalizeTimeoutSeconds(Integer timeoutSeconds) {
        if (timeoutSeconds == null) {
            return DEFAULT_TIMEOUT_SECONDS;
        }
        int value = timeoutSeconds.intValue();
        if (value < 1) {
            return 1;
        }
        if (value > 30) {
            return 30;
        }
        return value;
    }

    /** 解析请求头 JSON；非法内容返回空 map（发布期已拦截，这里只做运行期兜底）。 */
    public static Map<String, String> parseHeaders(String headersJson) {
        Map<String, String> result = new LinkedHashMap<String, String>();
        if (headersJson == null || headersJson.trim().isEmpty()) {
            return result;
        }
        try {
            Map<String, Object> raw = JsonUtils.parseMap(headersJson);
            if (raw != null) {
                for (Map.Entry<String, Object> entry : raw.entrySet()) {
                    if (entry.getKey() != null && entry.getValue() != null) {
                        result.put(entry.getKey(), String.valueOf(entry.getValue()));
                    }
                }
            }
        } catch (RuntimeException e) {
            log.warn("[flow-callback] 请求头 JSON 无法解析，忽略自定义请求头：{}", e.getMessage());
        }
        return result;
    }

    private String readStream(InputStream input) {
        if (input == null) {
            return null;
        }
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8))) {
            StringBuilder builder = new StringBuilder();
            int ch;
            while ((ch = reader.read()) != -1) {
                builder.append((char) ch);
                if (builder.length() >= READ_CAP_CHARS) {
                    break;
                }
            }
            return builder.toString();
        } catch (Exception e) {
            return null;
        }
    }

    public static String truncate(String value, int max) {
        if (value == null) {
            return null;
        }
        return value.length() > max ? value.substring(0, max) : value;
    }
}
