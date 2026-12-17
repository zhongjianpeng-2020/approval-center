package com.ac.flow.model.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.Version;
import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 流程模型（flow_model，PLAN 2.3）：nodeJson 存 nodes/edges DSL（PLAN 5.2）。
 * version_no 业务版本，version_no_row 乐观锁列。
 */
@Data
@TableName("flow_model")
public class FlowModel implements Serializable {

    private static final long serialVersionUID = 1L;

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;

    private String flowCode;

    private String flowName;

    private String category;

    private String formCode;

    private Integer versionNo;

    /** 0 草稿 1 已发布 2 已停用。 */
    private Integer status;

    private Integer allowWithdraw;

    private String nodeJson;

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

    @Version
    private Integer versionNoRow;
}
