package com.ac.open.entity;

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
 * 回调日志（open_callback_log）：
 * status：0 待发 / 1 成功 / 2 失败（死信，可手工 replay）；
 * retry_count：已执行的重试次数（0 表示只发过首次请求）；
 * next_retry_time：下一次重试时间；首次请求失败后 1 分钟、第二次失败后 5 分钟、第三次失败后 30 分钟。
 */
@Data
@TableName("open_callback_log")
public class OpenCallbackLog implements Serializable {

    private static final long serialVersionUID = 1L;

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;

    private String appKey;

    private String eventType;

    private String instanceNo;

    private String payload;

    private Integer responseCode;

    private String responseBody;

    private Integer retryCount;

    private Integer status;

    private LocalDateTime nextRetryTime;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createdTime;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updatedTime;

    @TableLogic
    private Integer deleted;
}
