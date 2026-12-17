package com.ac.common.util;

import com.ac.common.web.BizException;
import com.ac.common.web.ResultCode;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;

/**
 * 时间参数解析工具：兼容前端 el-date-picker 的多种提交格式。
 * 支持 yyyy-MM-dd HH:mm:ss / yyyy-MM-dd HH:mm / ISO（T 分隔）/ 仅日期（按当日 00:00:00）。
 * 解析失败统一抛 40001，避免 500。
 */
public final class DateTimeUtils {

    private static final DateTimeFormatter SPACE_SECONDS = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final DateTimeFormatter SPACE_MINUTES = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private DateTimeUtils() {
    }

    /** 宽松解析；空值返回 null（由调用方决定是否必填）。 */
    public static LocalDateTime parseFlexible(String value, String label) {
        if (value == null || value.trim().isEmpty()) {
            return null;
        }
        String text = value.trim().replace('T', ' ');
        if (text.length() > 19) {
            text = text.substring(0, 19);
        }
        try {
            return LocalDateTime.parse(text, SPACE_SECONDS);
        } catch (DateTimeParseException ignored) {
            // 继续尝试其它格式
        }
        try {
            return LocalDateTime.parse(text, SPACE_MINUTES);
        } catch (DateTimeParseException ignored) {
            // 继续尝试其它格式
        }
        try {
            return LocalDate.parse(text, DateTimeFormatter.ISO_LOCAL_DATE).atStartOfDay();
        } catch (DateTimeParseException ignored) {
            // 落到下方统一报错
        }
        throw new BizException(ResultCode.PARAM_INVALID.getCode(),
                "参数校验失败：" + label + "格式应为 yyyy-MM-dd HH:mm:ss");
    }

    /** 统一输出格式（日志用；对外 JSON 仍走 Jackson 默认 ISO 格式，与其它接口一致）。 */
    public static String format(LocalDateTime time) {
        return time == null ? null : time.format(SPACE_SECONDS);
    }
}
