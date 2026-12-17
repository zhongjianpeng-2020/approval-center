package com.ac.flow.task.entity;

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
 * 审批记录（flow_record，PLAN 2.3，只增不改）：SUBMIT / APPROVE / REJECT / RETURN / WITHDRAW / TERMINATE。
 */
@Data
@TableName("flow_record")
public class FlowRecord implements Serializable {

    private static final long serialVersionUID = 1L;

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;

    private Long instanceId;

    private Long taskId;

    private String nodeCode;

    private String nodeName;

    private String action;

    private Long operatorId;

    private String operatorName;

    private String opinion;

    private String targetNodeCode;

    private String clientType;

    private String ip;

    private String traceId;

    @TableField(fill = FieldFill.INSERT)
    private Long createdBy;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createdTime;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    private Long updatedBy;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updatedTime;

    @TableLogic
    private Integer deleted;

    private Integer versionNo;
}
