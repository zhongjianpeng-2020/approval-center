package com.ac.log.util;

import javax.servlet.http.HttpServletRequest;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 日志采集公共工具：
 * 1) IP / User-Agent 提取：X-Forwarded-For 优先（取第一个非空地址），其次 X-Real-IP，最后 remoteAddr；
 * 2) 写操作判定：HTTP 方法非 GET、OPTIONS、HEAD；
 * 3) 模块映射：按 URI 第一段（/api/v1/{segment}）映射为中文模块名，未知直接用第一段；
 * 4) 操作类型：POST 新增 / PUT 修改 / DELETE 删除 / 其它用方法名；
 * 5) 脱敏：password / oldPassword / newPassword / appSecret / secret / token / salt 等键的值替换为 ******，
 *    同时覆盖 JSON 键值对、query string 与 form-urlencoded 三种形态。
 */
public final class LogWebUtils {

    public static final String MASK = "******";

    private static final Map<String, String> MODULE_NAMES = new HashMap<String, String>();

    static {
        MODULE_NAMES.put("users", "用户管理");
        MODULE_NAMES.put("roles", "角色管理");
        MODULE_NAMES.put("depts", "部门管理");
        MODULE_NAMES.put("menus", "菜单管理");
        MODULE_NAMES.put("dicts", "字典管理");
        MODULE_NAMES.put("flows", "流程");
        MODULE_NAMES.put("forms", "表单");
        MODULE_NAMES.put("instances", "审批实例");
        MODULE_NAMES.put("tasks", "审批任务");
        MODULE_NAMES.put("cc", "抄送");
        MODULE_NAMES.put("delegates", "委托");
        MODULE_NAMES.put("open-apps", "开放应用");
        MODULE_NAMES.put("callbacks", "回调");
        MODULE_NAMES.put("files", "文件");
        MODULE_NAMES.put("messages", "消息");
        MODULE_NAMES.put("auth", "认证");
        MODULE_NAMES.put("logs", "日志");
        MODULE_NAMES.put("reports", "统计报表");
    }

    /** 敏感键：键名（忽略大小写）包含以下任一词即脱敏。 */
    private static final String SENSITIVE_KEY = "[a-z0-9_]*(?:password|passwd|pwd|secret|token|salt)[a-z0-9_]*";

    /** JSON 形态："key": "value" / "key":123 值替换为 "******"。 */
    private static final Pattern JSON_SENSITIVE = Pattern.compile(
            "(?i)(\"" + SENSITIVE_KEY + "\"\\s*:\\s*)\"(?:\\\\.|[^\"\\\\])*\"");

    /** query / form 形态：key=value（分隔符为 ? 或 &），值替换为 ******。 */
    private static final Pattern PARAM_SENSITIVE = Pattern.compile(
            "(?i)((?:^|[?&])" + SENSITIVE_KEY + "=)[^&#\\s]*");

    private LogWebUtils() {
    }

    /** 客户端 IP：X-Forwarded-For 第一个地址优先，其次 X-Real-IP，最后 remoteAddr。 */
    public static String clientIp(HttpServletRequest request) {
        if (request == null) {
            return null;
        }
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.trim().isEmpty()) {
            String first = forwarded.split(",")[0].trim();
            if (!first.isEmpty() && !"unknown".equalsIgnoreCase(first)) {
                return first;
            }
        }
        String realIp = request.getHeader("X-Real-IP");
        if (realIp != null && !realIp.trim().isEmpty() && !"unknown".equalsIgnoreCase(realIp.trim())) {
            return realIp.trim();
        }
        return request.getRemoteAddr();
    }

    public static String userAgent(HttpServletRequest request) {
        return request == null ? null : request.getHeader("User-Agent");
    }

    /** 写操作：非 GET、OPTIONS、HEAD。 */
    public static boolean isWriteMethod(String method) {
        if (method == null) {
            return false;
        }
        return !"GET".equalsIgnoreCase(method) && !"OPTIONS".equalsIgnoreCase(method) && !"HEAD".equalsIgnoreCase(method);
    }

    /** 按 URI 第一段映射模块名；未知直接用第一段。 */
    public static String moduleOf(String uri) {
        String path = uri == null ? "" : uri;
        int query = path.indexOf('?');
        if (query >= 0) {
            path = path.substring(0, query);
        }
        int semicolon = path.indexOf(';');
        if (semicolon >= 0) {
            path = path.substring(0, semicolon);
        }
        String rest;
        if (path.startsWith("/api/v1/")) {
            rest = path.substring("/api/v1/".length());
        } else if (path.startsWith("/")) {
            rest = path.substring(1);
        } else {
            rest = path;
        }
        int slash = rest.indexOf('/');
        String segment = slash >= 0 ? rest.substring(0, slash) : rest;
        if (segment.isEmpty()) {
            return "未知";
        }
        String mapped = MODULE_NAMES.get(segment);
        String name = mapped != null ? mapped : segment;
        return name.length() > 50 ? name.substring(0, 50) : name;
    }

    /** POST 新增 / PUT 修改 / DELETE 删除 / 其它用方法名。 */
    public static String actionOf(String method) {
        if ("POST".equalsIgnoreCase(method)) {
            return "新增";
        }
        if ("PUT".equalsIgnoreCase(method)) {
            return "修改";
        }
        if ("DELETE".equalsIgnoreCase(method)) {
            return "删除";
        }
        return method == null ? "未知" : method.toUpperCase();
    }

    /**
     * 敏感字段脱敏：返回替换后的文本（输入为 null 时返回 null）。
     * 先按 JSON 键值对替换（值含引号转义也能整体吃掉），再按 query/form 的 key=value 替换；
     * 替换只改敏感键的值，不改键名，便于审计看出「哪个字段被脱敏」。
     */
    public static String maskSensitive(String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        String masked = JSON_SENSITIVE.matcher(text).replaceAll("$1\"" + MASK + "\"");
        masked = PARAM_SENSITIVE.matcher(masked).replaceAll("$1" + Matcher.quoteReplacement(MASK));
        return masked;
    }

    /**
     * 组装 request_params：query string 与请求体（JSON / form）尽量拼接，先脱敏后截断。
     * 两者都有时用 & 连接；都为空返回 null；结果超过 maxLength 截断。
     */
    public static String buildRequestParams(String queryString, String body, int maxLength) {
        String query = maskSensitive(trimToNull(queryString));
        String payload = maskSensitive(trimToNull(body));
        StringBuilder builder = new StringBuilder();
        if (query != null) {
            builder.append(query);
        }
        if (payload != null) {
            if (builder.length() > 0) {
                builder.append('&');
            }
            builder.append(payload);
        }
        if (builder.length() == 0) {
            return null;
        }
        return builder.length() > maxLength ? builder.substring(0, maxLength) : builder.toString();
    }

    public static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
