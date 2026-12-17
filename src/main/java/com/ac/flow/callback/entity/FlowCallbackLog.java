package com.ac.flow.callback.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 自定义回调节点日志（flow_callback_log）：
 * status：0 待发（首次尚未发出/待 scanner 兜底） / 1 成功 / 2 失败或死信；
 * retry_count：已执行的重试次数（0 表示只发过首次请求）；
 * next_retry_time：下一次可发送时间（首次为插入时刻；失败后按 1/5/30 分钟退避；成功/死信置 null）。
 * 说明：callback_headers / timeout_seconds 是为了让重试与手工重放能按节点配置原样重发而持久化的字段，
 * 需求给定的字段清单未列出，但缺少它们则重试/重放无法携带自定义请求头与超时。
 */
@Data
@TableName("flow_callback_log")
public class FlowCallbackLog implements Serializable {

    private static final long serialVersionUID = 1L;

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;

    private Long instanceId;

    private String instanceNo;

    private String flowCode;

    private String nodeCode;

    private String nodeName;

    private String url;

    private String method;

    /** 占位符替换后的请求体（GET 时为 null）。 */
    private String requestBody;

    /** 请求头 JSON 对象字符串（已校验），重试/重放时原样重发。 */
    private String callbackHeaders;

    /** 请求超时秒数（1-30）。 */
    private Integer timeoutSeconds;

    private Integer responseCode;

    private String responseBody;

    private String error;

    /** 0 待发 / 1 成功 / 2 失败（死信可手工重放）。 */
    private Integer status;

    private Integer retryCount;

    private LocalDateTime nextRetryTime;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createdTime;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updatedTime;

    @TableLogic
    private Integer deleted;

    private Integer versionNo;
}
