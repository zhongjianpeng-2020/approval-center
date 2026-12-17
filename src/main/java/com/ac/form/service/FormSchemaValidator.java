package com.ac.form.service;

import com.ac.common.util.JsonUtils;
import com.ac.common.web.BizException;
import com.ac.common.web.ResultCode;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * 表单 Schema 校验（PLAN 3.5）：
 * 1) 结构校验：合法 JSON、含 fields 数组、每项含 fieldKey / widget 且 widget 在枚举内、fieldKey 不重复；
 * 2) 数据校验：必填、number/amount 数值与 min/max、date/datetime 格式、maxLength、pattern。
 * 所有失败统一 40001，msg 直接指明字段。
 */
public final class FormSchemaValidator {

    /**
     * 前端表单设计器可用的控件枚举（与 static/js/views/form.js 的 WIDGETS 保持一致）。
     * "input" 为历史别名，等价于 "text"，保留是为了兼容旧数据。
     */
    private static final Set<String> WIDGETS = new HashSet<String>(Arrays.asList(
            "text", "input", "textarea", "number", "amount", "date", "datetime",
            "select", "radio", "checkbox", "dept", "user", "attachment"));

    /** 附件控件单次最多上传的文件数：前端附件数组长度上限，超出即 40001。 */
    public static final int MAX_ATTACHMENT_COUNT = 10;

    /** 前端可选的控件集合，供测试与前端保持一致。 */
    public static Set<String> widgets() {
        return new HashSet<String>(WIDGETS);
    }

    private static final Pattern DATE = Pattern.compile("^\\d{4}-\\d{2}-\\d{2}$");
    private static final Pattern DATETIME = Pattern.compile("^\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}$");

    private FormSchemaValidator() {
    }

    /** 结构校验并返回 fields 列表；失败抛 40001。 */
    public static List<Map<String, Object>> requireFields(String schemaJson) {
        if (schemaJson == null || schemaJson.trim().isEmpty()) {
            throw invalid("表单 Schema 不能为空");
        }
        Map<String, Object> root;
        try {
            root = JsonUtils.parseMap(schemaJson);
        } catch (RuntimeException e) {
            throw invalid("表单 Schema 不是合法 JSON");
        }
        Object fieldsObject = root.get("fields");
        if (!(fieldsObject instanceof List)) {
            throw invalid("表单 Schema 缺少 fields 数组");
        }
        List<Map<String, Object>> fields = new ArrayList<Map<String, Object>>();
        Set<String> keys = new HashSet<String>();
        int index = 0;
        for (Object item : (List<?>) fieldsObject) {
            index++;
            if (!(item instanceof Map)) {
                throw invalid("表单 Schema 第 " + index + " 个字段不是对象");
            }
            Map<String, Object> field = asMap(item);
            String fieldKey = text(field.get("fieldKey"));
            if (fieldKey == null || fieldKey.isEmpty()) {
                throw invalid("表单 Schema 第 " + index + " 个字段缺少 fieldKey");
            }
            if (!keys.add(fieldKey)) {
                throw invalid("表单 Schema 字段 fieldKey 重复：" + fieldKey);
            }
            String widget = text(field.get("widget"));
            if (widget == null || widget.isEmpty()) {
                throw invalid("表单字段 " + fieldKey + " 缺少 widget");
            }
            if (!WIDGETS.contains(widget)) {
                throw invalid("表单字段 " + fieldKey + " 的 widget 不合法：" + widget);
            }
            fields.add(field);
        }
        return fields;
    }

    /** 数据校验，失败抛 40001（msg 形如「参数校验失败：请假事由不能为空」）。 */
    public static void validateData(String schemaJson, Map<String, Object> formData) {
        List<Map<String, Object>> fields = requireFields(schemaJson);
        Map<String, Object> data = formData == null ? new LinkedHashMap<String, Object>() : formData;
        for (Map<String, Object> field : fields) {
            String fieldKey = text(field.get("fieldKey"));
            String label = text(field.get("label"));
            if (label == null || label.isEmpty()) {
                label = fieldKey;
            }
            String widget = text(field.get("widget"));
            Object value = data.get(fieldKey);
            boolean blank = isBlank(value);
            if (isTrue(field.get("required")) && blank) {
                throw invalid(label + "不能为空");
            }
            if (blank) {
                continue;
            }
            // 附件字段：值是数组（新前端的真实文件，形如 [{fileId, fileName}]）时走数组校验；
            // 值是字符串（历史「a.pdf, http://x」文本）时完全保持原行为，不能报错。
            boolean attachmentArray = "attachment".equals(widget) && value instanceof List;
            Map<String, Object> rules = field.get("rules") instanceof Map
                    ? asMap(field.get("rules")) : new LinkedHashMap<String, Object>();
            Integer maxLength = intOf(rules.get("maxLength"));
            // 数组的 String.valueOf 是 JSON 串，不是文本长度：attachment 数组不套用 maxLength
            if (!attachmentArray && maxLength != null && valueText(value).length() > maxLength.intValue()) {
                throw invalid(label + "长度不能超过 " + maxLength);
            }
            if ("number".equals(widget) || "amount".equals(widget)) {
                BigDecimal decimal;
                try {
                    decimal = new BigDecimal(valueText(value));
                } catch (NumberFormatException e) {
                    throw invalid(label + "必须是数字");
                }
                BigDecimal min = decimalOf(rules.get("min"));
                BigDecimal max = decimalOf(rules.get("max"));
                if (min != null && decimal.compareTo(min) < 0) {
                    throw invalid(label + "不能小于 " + min.stripTrailingZeros().toPlainString());
                }
                if (max != null && decimal.compareTo(max) > 0) {
                    throw invalid(label + "不能大于 " + max.stripTrailingZeros().toPlainString());
                }
            }
            if ("date".equals(widget) && !DATE.matcher(valueText(value)).matches()) {
                throw invalid(label + "格式应为 yyyy-MM-dd");
            }
            if ("datetime".equals(widget) && !DATETIME.matcher(valueText(value)).matches()) {
                throw invalid(label + "格式应为 yyyy-MM-dd HH:mm:ss");
            }
            String pattern = text(rules.get("pattern"));
            if (!attachmentArray && pattern != null && !pattern.isEmpty()) {
                try {
                    if (!Pattern.compile(pattern).matcher(valueText(value)).matches()) {
                        throw invalid(label + "格式不正确");
                    }
                } catch (PatternSyntaxException e) {
                    // 非法正则由表单定义方负责，运行期忽略，避免阻塞发起
                }
            }
            if (attachmentArray) {
                validateAttachments(label, (List<?>) value);
            }
        }
    }

    /** 字段数；结构非法返回 0（列表展示用，不抛异常）。 */
    public static int fieldCount(String schemaJson) {
        try {
            return requireFields(schemaJson).size();
        } catch (BizException e) {
            return 0;
        }
    }

    /**
     * 附件数组校验（契约：attachment 的值形如
     * [{"fileId":"2132...","fileName":"合同.pdf"}]）：数组长度 ≤ 10，
     * 每项必须是对象且 fileId、fileName 均非空，任意一项不合法即 40001。
     */
    private static void validateAttachments(String label, List<?> files) {
        if (files.size() > MAX_ATTACHMENT_COUNT) {
            throw invalid(label + "最多只能上传 " + MAX_ATTACHMENT_COUNT + " 个附件");
        }
        for (int i = 0; i < files.size(); i++) {
            Object item = files.get(i);
            String position = label + "第 " + (i + 1) + " 个附件";
            if (!(item instanceof Map)) {
                throw invalid(position + "格式不正确，应为 {fileId, fileName} 对象");
            }
            Map<String, Object> attachment = asMap(item);
            String fileId = text(attachment.get("fileId"));
            if (fileId == null || fileId.isEmpty()) {
                throw invalid(position + "缺少 fileId");
            }
            String fileName = text(attachment.get("fileName"));
            if (fileName == null || fileName.isEmpty()) {
                throw invalid(position + "缺少 fileName");
            }
        }
    }

    public static boolean isBlank(Object value) {
        if (value == null) {
            return true;
        }
        if (value instanceof CharSequence) {
            return value.toString().trim().isEmpty();
        }
        if (value instanceof Collection) {
            return ((Collection<?>) value).isEmpty();
        }
        if (value instanceof Map) {
            return ((Map<?, ?>) value).isEmpty();
        }
        return false;
    }

    private static String valueText(Object value) {
        if (value == null) {
            return "";
        }
        if (value instanceof BigDecimal) {
            return ((BigDecimal) value).toPlainString();
        }
        return String.valueOf(value);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asMap(Object value) {
        return (Map<String, Object>) value;
    }

    private static String text(Object value) {
        return value == null ? null : String.valueOf(value).trim();
    }

    private static boolean isTrue(Object value) {
        if (value instanceof Boolean) {
            return (Boolean) value;
        }
        return value != null && "true".equalsIgnoreCase(String.valueOf(value).trim());
    }

    private static Integer intOf(Object value) {
        if (value == null) {
            return null;
        }
        try {
            return Integer.valueOf(String.valueOf(value).trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static BigDecimal decimalOf(Object value) {
        if (value == null) {
            return null;
        }
        try {
            return new BigDecimal(String.valueOf(value).trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static BizException invalid(String detail) {
        return new BizException(ResultCode.PARAM_INVALID.getCode(), "参数校验失败：" + detail);
    }
}
