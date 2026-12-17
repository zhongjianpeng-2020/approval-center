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
 * 审批任务（flow_task，PLAN 2.3）。
 * task_status：0 待处理 1 已同意 2 已拒绝 3 已转办 4 已退回 5 已失效 6 已加签等待。
 * 6 只用于「前加签」：本人任务被前置加签后置 6（本人待办消失），全部前加签任务处理完后恢复 0。
 * source_type：0 正常 / 1 转办 / 2 加签，见 TaskSourceType。
 * sign_type：null 非加签 / BEFORE 前加签 / AFTER 后加签（加签任务与转办继承件都带该标记）。
 */
@Data
@TableName("flow_task")
public class FlowTask implements Serializable {

    private static final long serialVersionUID = 1L;

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;

    private Long instanceId;

    private String instanceNo;

    private String nodeCode;

    private String nodeName;

    private String nodeType;

    private Integer taskStatus;

    private Long assigneeId;

    private String assigneeName;

    private String signMode;

    private Integer sortNo;

    private Integer sourceType;

    private Long sourceTaskId;

    /**
     * 委托任务的原处理人（source_type=3 时非空）：
     * 任务实际处理人是受托人，这里记录「本来该谁处理」，便于详情/审计追溯。
     */
    private Long originalAssigneeId;

    private String originalAssigneeName;

    /** 加签形态：null 非加签 / BEFORE 前加签 / AFTER 后加签（转办任务继承原任务的取值）。 */
    private String signType;

    private String opinion;

    /** 任务生成时间（列 create_time）。 */
    private LocalDateTime createTime;

    private LocalDateTime handleTime;

    private LocalDateTime dueTime;

    private Integer timeoutFlag;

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
