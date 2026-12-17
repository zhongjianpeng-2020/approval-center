package com.ac.common.util;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/**
 * 版本对比通用工具：把定义对象转成 Map 后逐字段比较。
 * 对象/数组用 JSON 字符串作为比较与展示值；字符串/数字/布尔直接展示。
 */
public final class DefDiffUtils {

    private DefDiffUtils() {
    }

    /** 对象 -> Map（通过统一的 JsonUtils，字段顺序稳定）。 */
    public static Map<String, Object> toMap(Object bean) {
        if (bean == null) {
            return new LinkedHashMap<String, Object>();
        }
        return JsonUtils.parseMap(JsonUtils.toJson(bean));
    }

    /** 可读展示值：字符串原样，数字/布尔 String.valueOf，对象/数组 JSON 字符串，null 为 null。 */
    public static String display(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof String) {
            return (String) value;
        }
        if (value instanceof Number || value instanceof Boolean) {
            return String.valueOf(value);
        }
        return JsonUtils.toJson(value);
    }

    private static String canonical(Object value) {
        if (value == null) {
            return "\u0000null";
        }
        if (value instanceof String) {
            return "s:" + value;
        }
        return "j:" + JsonUtils.toJson(value);
    }

    /**
     * 比较两个定义对象：先按 fieldOrder 顺序输出，再追加两边多出来的字段（按字段名排序）。
     * 仅输出值有差异的字段；from/to 为可读 JSON 字符串。
     */
    public static List<FieldDiff> diff(Object from, Object to, List<String> fieldOrder) {
        Map<String, Object> left = toMap(from);
        Map<String, Object> right = toMap(to);
        LinkedHashSet<String> keys = new LinkedHashSet<String>();
        if (fieldOrder != null) {
            keys.addAll(fieldOrder);
        }
        TreeSet<String> extra = new TreeSet<String>();
        extra.addAll(left.keySet());
        extra.addAll(right.keySet());
        extra.removeAll(keys);
        keys.addAll(extra);
        List<FieldDiff> diffs = new ArrayList<FieldDiff>();
        for (String key : keys) {
            Object a = left.get(key);
            Object b = right.get(key);
            if (canonical(a).equals(canonical(b))) {
                continue;
            }
            diffs.add(new FieldDiff(key, display(a), display(b)));
        }
        return diffs;
    }

    /** 单字段差异：{field, from, to}，from/to 均为可读 JSON 字符串（缺省侧为 null）。 */
    public static class FieldDiff {

        private String field;
        private String from;
        private String to;

        public FieldDiff() {
        }

        public FieldDiff(String field, String from, String to) {
            this.field = field;
            this.from = from;
            this.to = to;
        }

        public String getField() {
            return field;
        }

        public void setField(String field) {
            this.field = field;
        }

        public String getFrom() {
            return from;
        }

        public void setFrom(String from) {
            this.from = from;
        }

        public String getTo() {
            return to;
        }

        public void setTo(String to) {
            this.to = to;
        }
    }
}
