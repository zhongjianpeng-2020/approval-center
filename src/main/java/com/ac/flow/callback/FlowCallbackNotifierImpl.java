package com.ac.flow.callback;

import com.ac.common.util.JsonUtils;
import com.ac.flow.callback.entity.FlowCallbackLog;
import com.ac.flow.callback.mapper.FlowCallbackLogMapper;
import com.ac.flow.engine.NodeDef;
import com.ac.flow.instance.entity.FlowInstance;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 自定义回调节点：占位符替换 → 写 flow_callback_log（status=0 待发）→ 事务提交后异步发送。
 * 1) 同一实例每次经过 callback 节点各写一条日志（退回后重新经过会再次触发，符合「走到该节点就发一次」）；
 * 2) 请求体/URL 支持占位符：${instanceId} ${instanceNo} ${title} ${flowCode} ${flowName}
 *    ${initiatorId} ${initiatorName} ${deptId} ${deptName} ${status} ${nodeCode} ${nodeName}
 *    ${timestamp} 以及 ${formData.<fieldKey>}；缺失值替换为空串，对象/数组字段序列化为 JSON；
 * 3) GET 忽略请求体；POST 默认 Content-Type: application/json;charset=UTF-8（可被 callbackHeaders 覆盖）；
 * 4) 所有异常在这里吞掉并记日志，审批主流程完全无感。
 */
@Component
public class FlowCallbackNotifierImpl implements FlowCallbackNotifier {

    private static final Logger log = LoggerFactory.getLogger(FlowCallbackNotifierImpl.class);

    private static final Pattern PLACEHOLDER = Pattern.compile("\\$\\{([^}]+)}");
    private static final String FORM_DATA_PREFIX = "formData.";

    private final FlowCallbackLogMapper flowCallbackLogMapper;
    private final FlowCallbackDispatcher dispatcher;

    public FlowCallbackNotifierImpl(FlowCallbackLogMapper flowCallbackLogMapper,
                                    FlowCallbackDispatcher dispatcher) {
        this.flowCallbackLogMapper = flowCallbackLogMapper;
        this.dispatcher = dispatcher;
    }

    @Override
    public void nodeReached(FlowInstance instance, NodeDef node) {
        try {
            doNotify(instance, node);
        } catch (Throwable e) {
            // 回调绝不能影响主流程：异常只落日志
            log.error("[flow-callback] 回调节点处理失败 instanceNo={} node={}（主流程不受影响）",
                    instance == null ? null : instance.getInstanceNo(), node == null ? null : node.getNodeCode(), e);
        }
    }

    private void doNotify(FlowInstance instance, NodeDef node) {
        if (instance == null || node == null) {
            return;
        }
        Map<String, Object> formData;
        try {
            formData = JsonUtils.parseMap(instance.getFormDataJson());
        } catch (RuntimeException e) {
            formData = new LinkedHashMap<String, Object>();
        }
        Map<String, String> vars = variables(instance, node);
        String method = FlowCallbackSender.normalizeMethod(node.getCallbackMethod());
        String url = render(node.getCallbackUrl() == null ? "" : node.getCallbackUrl().trim(), vars, formData);
        // GET 忽略请求体；POST 渲染模板（未配置视为空串）
        String body = "POST".equals(method)
                ? render(node.getCallbackBody() == null ? "" : node.getCallbackBody(), vars, formData) : null;
        LocalDateTime now = LocalDateTime.now();
        FlowCallbackLog row = new FlowCallbackLog();
        row.setInstanceId(instance.getId());
        row.setInstanceNo(instance.getInstanceNo());
        row.setFlowCode(instance.getFlowCode());
        row.setNodeCode(node.getNodeCode());
        row.setNodeName(nodeName(node));
        row.setUrl(url);
        row.setMethod(method);
        row.setRequestBody(body);
        row.setCallbackHeaders(node.getCallbackHeaders() == null ? null : node.getCallbackHeaders().trim());
        row.setTimeoutSeconds(Integer.valueOf(
                FlowCallbackSender.normalizeTimeoutSeconds(node.getCallbackTimeoutSeconds())));
        row.setRetryCount(Integer.valueOf(0));
        row.setStatus(Integer.valueOf(0));
        // 待发记录的 next_retry_time = 插入时刻：正常由 afterCommit 立即异步发送；
        // 若异步任务被线程池拒绝/进程中断，扫描器会在下一个 30 秒周期兜底捞起。
        row.setNextRetryTime(now);
        flowCallbackLogMapper.insert(row);
        log.info("[flow-callback] 写入回调日志 id={} instanceNo={} node={} method={} url={} status=0",
                row.getId(), instance.getInstanceNo(), node.getNodeCode(), method, url);
        scheduleDispatch(row.getId());
    }

    /** 事务内只落库，HTTP 必须等提交后异步发送：回滚时日志行一起消失，不会出现「流程没走到却已回调」。 */
    private void scheduleDispatch(final Long logId) {
        final Runnable task = new Runnable() {
            @Override
            public void run() {
                dispatcher.dispatchAsync(logId);
            }
        };
        try {
            if (TransactionSynchronizationManager.isSynchronizationActive()) {
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override
                    public void afterCommit() {
                        task.run();
                    }
                });
                return;
            }
        } catch (IllegalStateException e) {
            log.debug("[flow-callback] 当前无事务同步，直接异步发送 id={}", logId);
        }
        task.run();
    }

    private Map<String, String> variables(FlowInstance instance, NodeDef node) {
        Map<String, String> vars = new LinkedHashMap<String, String>();
        vars.put("instanceId", text(instance.getId()));
        vars.put("instanceNo", text(instance.getInstanceNo()));
        vars.put("title", text(instance.getTitle()));
        vars.put("flowCode", text(instance.getFlowCode()));
        vars.put("flowName", text(instance.getFlowName()));
        vars.put("initiatorId", text(instance.getInitiatorId()));
        vars.put("initiatorName", text(instance.getInitiatorName()));
        vars.put("deptId", text(instance.getDeptId()));
        vars.put("deptName", text(instance.getDeptName()));
        vars.put("status", text(instance.getStatus()));
        vars.put("nodeCode", text(node.getNodeCode()));
        vars.put("nodeName", nodeName(node));
        vars.put("timestamp", String.valueOf(System.currentTimeMillis()));
        return vars;
    }

    private static String text(Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    private String nodeName(NodeDef node) {
        return node.getNodeName() == null || node.getNodeName().trim().isEmpty()
                ? node.getNodeCode() : node.getNodeName().trim();
    }

    /**
     * 简单字符串替换：${key} 按 vars 取值，${formData.fieldKey} 取表单字段值；缺失一律空串。
     * 不做表达式求值，也不递归替换替换结果中的占位符。
     */
    public static String render(String template, Map<String, String> vars, Map<String, Object> formData) {
        if (template == null || template.isEmpty()) {
            return template;
        }
        Matcher matcher = PLACEHOLDER.matcher(template);
        StringBuffer result = new StringBuffer();
        while (matcher.find()) {
            String key = matcher.group(1);
            String value = resolve(key, vars, formData);
            matcher.appendReplacement(result, Matcher.quoteReplacement(value));
        }
        matcher.appendTail(result);
        return result.toString();
    }

    private static String resolve(String key, Map<String, String> vars, Map<String, Object> formData) {
        if (key.startsWith(FORM_DATA_PREFIX)) {
            String fieldKey = key.substring(FORM_DATA_PREFIX.length());
            return formatValue(formData == null ? null : formData.get(fieldKey));
        }
        String value = vars == null ? null : vars.get(key);
        return value == null ? "" : value;
    }

    /** 表单字段值格式化：null → 空串；对象/数组 → JSON；其余 String.valueOf。 */
    private static String formatValue(Object value) {
        if (value == null) {
            return "";
        }
        if (value instanceof String) {
            return (String) value;
        }
        if (value instanceof Map || value instanceof Iterable || value.getClass().isArray()) {
            try {
                return JsonUtils.toJson(value);
            } catch (RuntimeException e) {
                return String.valueOf(value);
            }
        }
        return String.valueOf(value);
    }
}
