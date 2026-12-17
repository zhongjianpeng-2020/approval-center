package com.ac.flow.instance.entity;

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
 * 流程实例（flow_instance，PLAN 2.3）：单据主表 + 表单与流程版本快照。
 * 状态：1 审批中 2 已通过 3 已拒绝 4 已撤销 5 已终止（PLAN 2.6）。
 */
@Data
@TableName("flow_instance")
public class FlowInstance implements Serializable {

    private static final long serialVersionUID = 1L;

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;

    private String instanceNo;

    private String flowCode;

    private String flowName;

    private Integer flowVersion;

    private String formCode;

    private Integer formVersion;

    private String title;

    private String formDataJson;

    private String formSchemaJson;

    /** SELF_SELECT 节点的发起人选择快照：{"<nodeCode>":["<userId>"]}；无则 null。 */
    private String approverSelectionsJson;

    private Long initiatorId;

    private String initiatorName;

    private Long deptId;

    private String deptName;

    private String currentNodeCode;

    private String currentNodeName;

    private Integer status;

    private LocalDateTime startTime;

    private LocalDateTime endTime;

    private Integer durationSeconds;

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
