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
 * 登录日志（sys_log_login，FR-SYS-05）：登录成功与失败各记一条。
 * result：1 成功 / 0 失败；message 只写结果说明（失败原因），绝不写口令。
 * 与 MySQL 版同名表结构一一对应。
 */
@Data
@TableName("sys_log_login")
public class SysLogLogin implements Serializable {

    private static final long serialVersionUID = 1L;

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;

    private String username;

    private Long userId;

    private String ip;

    private String userAgent;

    /** 1 成功 0 失败。 */
    private Integer result;

    private String message;

    private LocalDateTime loginTime;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createdTime;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updatedTime;

    @TableLogic
    private Integer deleted;

    private Integer versionNo;
}
