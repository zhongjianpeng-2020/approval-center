package com.ac.flow.task.dto;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;

/** 实例当前任务（详情页 currentTasks[]，字段与前端 instance.js 一致）。 */
@Data
public class CurrentTaskVO implements Serializable {

    private static final long serialVersionUID = 1L;

    @JsonSerialize(using = ToStringSerializer.class)
    private Long taskId;

    private String nodeCode;

    private String nodeName;

    @JsonSerialize(using = ToStringSerializer.class)
    private Long assigneeId;

    private String assigneeName;

    private Integer taskStatus;

    private LocalDateTime createTime;

    /** 任务来源：NORMAL / TRANSFER / ADD_SIGN（转办、加签产生任务的可选展示字段）。 */
    private String sourceType;

    /** 加签形态：null（非加签）/ BEFORE 前加签 / AFTER 后加签，详情页据此区分加签方向。 */
    private String signType;

    /** 委托任务的原处理人（source_type=DELEGATE 时非空；实际处理人是 assigneeId）。 */
    @JsonSerialize(using = ToStringSerializer.class)
    private Long originalAssigneeId;

    private String originalAssigneeName;
}
