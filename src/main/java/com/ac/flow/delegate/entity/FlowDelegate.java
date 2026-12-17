package com.ac.flow.delegate.entity;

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
 * 委托（flow_delegate，需求 4.6.4）。
 * status：1 生效中 / 0 已停用；flow_scope：null 或空 = 全部流程，否则逗号分隔 flowCode。
 * V1 简化模型：委托期间任务直接派给受托人，原处理人不再持有该任务；委托到期后新任务不再委托，已生成任务保持不动。
 */
@Data
@TableName("flow_delegate")
public class FlowDelegate implements Serializable {

    private static final long serialVersionUID = 1L;

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;

    private Long delegatorId;

    private String delegatorName;

    private Long delegateId;

    private String delegateName;

    private String flowScope;

    private LocalDateTime startTime;

    private LocalDateTime endTime;

    private Integer status;

    private String remark;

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
