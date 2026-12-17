package com.ac.flow;

import com.ac.common.directory.UserDirectory;
import com.ac.common.web.BizException;
import com.ac.flow.callback.FlowCallbackNotifierImpl;
import com.ac.flow.engine.FlowDsl;
import com.ac.flow.engine.FlowDslValidator;
import com.ac.form.entity.FormDef;
import com.ac.form.service.FormDefService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 回调节点（nodeType=callback）发布期校验与占位符替换契约：
 * 1) 缺少 callbackUrl、非 http(s) 开头、method 非 POST/GET、timeout 越界、
 *    callbackHeaders 非 JSON 对象或值非字符串、callbackBody 超 10000 字符 → 61008；
 * 2) 合法配置（含默认值、GET、最长 body）必须通过；
 * 3) 占位符：业务字段、formData 字段（对象/数组转 JSON）、缺失值替换为空串，未知占位符不抛异常。
 */
public class FlowCallbackDslTest {

    private FlowDslValidator validator;

    @BeforeEach
    public void setUp() {
        FormDefService formDefService = mock(FormDefService.class);
        UserDirectory userDirectory = mock(UserDirectory.class);
        FormDef form = new FormDef();
        form.setFormCode("leave_form");
        form.setFormName("请假单");
        form.setStatus(Integer.valueOf(1));
        form.setVersionNo(Integer.valueOf(1));
        form.setSchemaJson("{\"version\":1,\"cols\":2,\"fields\":["
                + "{\"fieldKey\":\"reason\",\"label\":\"请假事由\",\"widget\":\"textarea\",\"required\":true},"
                + "{\"fieldKey\":\"days\",\"label\":\"请假天数\",\"widget\":\"number\",\"required\":true}]}");
        when(formDefService.getByCode("leave_form")).thenReturn(form);
        when(userDirectory.existsUser(any())).thenReturn(Boolean.TRUE);
        when(userDirectory.existsRole(any())).thenReturn(Boolean.TRUE);
        when(userDirectory.existsDept(any())).thenReturn(Boolean.TRUE);
        validator = new FlowDslValidator(formDefService, userDirectory);
    }

    /* ==================== 发布期校验：必须拒绝（61008） ==================== */

    @Test
    public void callbackNodeWithoutUrlIsRejected() {
        BizException e = assertIllegal(callbackDsl(callbackNode(null, null, null, null, null)));
        assertTrue(e.getMessage().contains("callbackUrl"), "msg 应指出缺少 callbackUrl，实际：" + e.getMessage());
    }

    @Test
    public void callbackNodeWithNonHttpUrlIsRejected() {
        BizException ftp = assertIllegal(callbackDsl("{\"nodeCode\":\"n_callback\",\"nodeType\":\"callback\","
                + "\"nodeName\":\"回调\",\"callbackUrl\":\"ftp://127.0.0.1/cb\"}"));
        assertTrue(ftp.getMessage().contains("callbackUrl"), "msg 应指出 callbackUrl 非法，实际：" + ftp.getMessage());
        BizException plain = assertIllegal(callbackDsl("{\"nodeCode\":\"n_callback\",\"nodeType\":\"callback\","
                + "\"nodeName\":\"回调\",\"callbackUrl\":\"127.0.0.1:9000/cb\"}"));
        assertTrue(plain.getMessage().contains("callbackUrl"), "msg 应指出 callbackUrl 非法，实际：" + plain.getMessage());
    }

    @Test
    public void callbackNodeWithInvalidMethodTimeoutHeadersOrBodyIsRejected() {
        String url = "http://127.0.0.1:9000/cb";
        BizException method = assertIllegal(callbackDsl(callbackNode(url, "PUT", null, null, null)));
        assertTrue(method.getMessage().contains("callbackMethod"), "msg 应指出 callbackMethod 非法：" + method.getMessage());

        BizException timeoutLow = assertIllegal(callbackDsl(callbackNode(url, "POST", null, null, Integer.valueOf(0))));
        assertTrue(timeoutLow.getMessage().contains("callbackTimeoutSeconds"), "msg 应指出超时越界：" + timeoutLow.getMessage());
        BizException timeoutHigh = assertIllegal(callbackDsl(callbackNode(url, "POST", null, null, Integer.valueOf(31))));
        assertTrue(timeoutHigh.getMessage().contains("callbackTimeoutSeconds"), "msg 应指出超时越界：" + timeoutHigh.getMessage());

        BizException notObject = assertIllegal(callbackDsl(callbackNode(url, "POST", "[\"a\",\"b\"]", null, null)));
        assertTrue(notObject.getMessage().contains("callbackHeaders"), "msg 应指出请求头不是 JSON 对象：" + notObject.getMessage());
        BizException notJson = assertIllegal(callbackDsl(callbackNode(url, "POST", "X-Token=abc", null, null)));
        assertTrue(notJson.getMessage().contains("callbackHeaders"), "msg 应指出请求头不是合法 JSON：" + notJson.getMessage());
        BizException valueNotString = assertIllegal(callbackDsl(callbackNode(url, "POST", "{\"X-Token\":123}", null, null)));
        assertTrue(valueNotString.getMessage().contains("callbackHeaders"), "msg 应指出请求头值必须为字符串：" + valueNotString.getMessage());
        BizException nullValue = assertIllegal(callbackDsl(callbackNode(url, "POST", "{\"X-Token\":null}", null, null)));
        assertTrue(nullValue.getMessage().contains("callbackHeaders"), "msg 应指出请求头值必须为字符串：" + nullValue.getMessage());

        StringBuilder bigBody = new StringBuilder();
        for (int i = 0; i < 10001; i++) {
            bigBody.append('x');
        }
        BizException bodyTooLong = assertIllegal(callbackDsl(callbackNode(url, "POST", null, bigBody.toString(), null)));
        assertTrue(bodyTooLong.getMessage().contains("callbackBody"), "msg 应指出请求体超长：" + bodyTooLong.getMessage());
    }

    /* ==================== 合法配置必须通过 ==================== */

    @Test
    public void validCallbackNodeConfigurationsAreAccepted() {
        String url = "http://127.0.0.1:9000/cb";
        // 最小配置：只有 callbackUrl → 默认 POST、5 秒、无头无体
        validator.validate(FlowDsl.parse(callbackDsl(callbackNode(url, null, null, null, null))), "leave_form");
        // 完整配置：POST + https + 请求头 + 占位符请求体 + 30 秒
        validator.validate(FlowDsl.parse(callbackDsl(callbackNode("https://example.com/hook", "POST",
                "{\"X-Token\":\"abc\"}", "{\"instanceNo\":\"${instanceNo}\",\"step\":\"done\"}", Integer.valueOf(30)))),
                "leave_form");
        // GET：method 写小写 get 也接受；timeout=1；body 忽略
        validator.validate(FlowDsl.parse(callbackDsl(callbackNode(url, "get", null, null, Integer.valueOf(1)))),
                "leave_form");
        // 边界：callbackBody 恰好 10000 字符
        StringBuilder body = new StringBuilder();
        for (int i = 0; i < 10000; i++) {
            body.append('y');
        }
        validator.validate(FlowDsl.parse(callbackDsl(callbackNode(url, "POST", null, body.toString(), null))),
                "leave_form");
    }

    /* ==================== 占位符替换 ==================== */

    @Test
    public void renderReplacesBusinessFieldsFormDataAndMissingValues() {
        Map<String, String> vars = new LinkedHashMap<String, String>();
        vars.put("instanceId", "1234567890123456789");
        vars.put("instanceNo", "AP20261216000001");
        vars.put("title", "请假-回调");
        vars.put("flowCode", "leave_callback_flow");
        vars.put("flowName", "回调流程");
        vars.put("initiatorId", "1001");
        vars.put("initiatorName", "系统管理员");
        vars.put("deptId", "1");
        vars.put("deptName", "集团总部");
        vars.put("status", "1");
        vars.put("nodeCode", "n_callback");
        vars.put("nodeName", "回调通知");
        vars.put("timestamp", "1797315000000");
        Map<String, Object> formData = new LinkedHashMap<String, Object>();
        formData.put("days", Integer.valueOf(2));
        formData.put("reason", "回家");
        Map<String, Object> nested = new LinkedHashMap<String, Object>();
        nested.put("k", "v");
        formData.put("obj", nested);
        formData.put("tags", Arrays.asList("a", "b"));

        String template = "no=${instanceNo}&title=${title}&code=${flowCode}&name=${flowName}"
                + "&init=${initiatorId}/${initiatorName}&dept=${deptId}/${deptName}&status=${status}"
                + "&node=${nodeCode}/${nodeName}&ts=${timestamp}&days=${formData.days}"
                + "&reason=${formData.reason}&obj=${formData.obj}&tags=${formData.tags}"
                + "&missing=[${noSuchKey}][${formData.noSuchField}]&literal=${}&&dollar=$x";
        String rendered = FlowCallbackNotifierImpl.render(template, vars, formData);
        assertEquals("no=AP20261216000001&title=请假-回调&code=leave_callback_flow&name=回调流程"
                        + "&init=1001/系统管理员&dept=1/集团总部&status=1"
                        + "&node=n_callback/回调通知&ts=1797315000000&days=2"
                        + "&reason=回家&obj={\"k\":\"v\"}&tags=[\"a\",\"b\"]"
                        + "&missing=[][]&literal=${}&&dollar=$x",
                rendered);
        // 占位符替换结果不二次递归：title 里的 ${...} 文本原样保留
        Map<String, String> recursiveVars = new LinkedHashMap<String, String>();
        recursiveVars.put("title", "${instanceNo}");
        recursiveVars.put("instanceNo", "AP1");
        assertEquals("value=${instanceNo}", FlowCallbackNotifierImpl.render("value=${title}", recursiveVars, formData));
    }

    /* ==================== 辅助 ==================== */

    private BizException assertIllegal(String json) {
        BizException e = assertThrows(BizException.class,
                () -> validator.validate(FlowDsl.parse(json), "leave_form"), "非法回调配置必须 61008");
        assertEquals(61008, e.getCode(), "错误码应为 61008，实际：" + e.getCode() + " msg=" + e.getMessage());
        return e;
    }

    private String callbackDsl(String callbackNodeJson) {
        return "{\"flowCode\":\"leave_callback_flow\",\"startNode\":\"n_start\",\"nodes\":["
                + "{\"nodeCode\":\"n_start\",\"nodeType\":\"start\",\"nodeName\":\"开始\"},"
                + "{\"nodeCode\":\"n_approval\",\"nodeType\":\"approval\",\"nodeName\":\"审批\","
                + "\"approverRule\":{\"ruleType\":\"USER\",\"values\":[\"1001\"]},\"signMode\":\"ANY\"},"
                + callbackNodeJson + ","
                + "{\"nodeCode\":\"n_end\",\"nodeType\":\"end\",\"nodeName\":\"结束\"}],"
                + "\"edges\":["
                + "{\"edgeType\":\"normal\",\"from\":\"n_start\",\"to\":\"n_approval\"},"
                + "{\"edgeType\":\"normal\",\"from\":\"n_approval\",\"to\":\"n_callback\"},"
                + "{\"edgeType\":\"normal\",\"from\":\"n_callback\",\"to\":\"n_end\"}]}";
    }

    private String callbackNode(String url, String method, String headersJson, String body, Integer timeout) {
        StringBuilder sb = new StringBuilder("{\"nodeCode\":\"n_callback\",\"nodeType\":\"callback\",\"nodeName\":\"回调通知\"");
        if (url != null) {
            sb.append(",\"callbackUrl\":").append(quote(url));
        }
        if (method != null) {
            sb.append(",\"callbackMethod\":").append(quote(method));
        }
        if (headersJson != null) {
            sb.append(",\"callbackHeaders\":").append(quote(headersJson));
        }
        if (body != null) {
            sb.append(",\"callbackBody\":").append(quote(body));
        }
        if (timeout != null) {
            sb.append(",\"callbackTimeoutSeconds\":").append(timeout.intValue());
        }
        sb.append("}");
        return sb.toString();
    }

    private String quote(String value) {
        return "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }
}
