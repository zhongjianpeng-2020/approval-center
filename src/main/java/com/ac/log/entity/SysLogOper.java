package com.ac.log.entity;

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
 * 操作日志（sys_log_oper，FR-SYS-05）：只记写操作（非 GET；OPTIONS/HEAD 排除），
 * 由 OperLogInterceptor 在 afterCompletion 采集；request_params / uri 中敏感键的值已脱敏，request_params 截断 2000 字符。
 * 与 MySQL 版同名表结构一一对应。
 */
@Data
@TableName("sys_log_oper")
public class SysLogOper implements Serializable {

    private static final long serialVersionUID = 1L;

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;

    private String module;

    private String action;

    private String method;

    private String uri;

    private String requestParams;

    private Integer httpStatus;

    /** 业务响应码（响应 JSON 的 code；解析不到为 null）。 */
    private Integer resultCode;

    private Integer costMs;

    private Long operatorId;

    private String operatorName;

    private String ip;

    private String traceId;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createdTime;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updatedTime;

    @TableLogic
    private Integer deleted;

    private Integer versionNo;
}
