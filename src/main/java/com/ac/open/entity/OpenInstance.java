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
 * 开放平台实例幂等映射（open_instance）：
 * (app_key, idempotency_key) 唯一，保证同一应用同一幂等键只创建一个实例；
 * instance_id / instance_no 是首次创建结果，重复请求直接返回这两列查到的实例。
 * 该表同时用于「实例由哪个应用创建」的回调归属判断。
 */
@Data
@TableName("open_instance")
public class OpenInstance implements Serializable {

    private static final long serialVersionUID = 1L;

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;

    private String appKey;

    private String idempotencyKey;

    private Long instanceId;

    private String instanceNo;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createdTime;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updatedTime;

    @TableLogic
    private Integer deleted;
}
