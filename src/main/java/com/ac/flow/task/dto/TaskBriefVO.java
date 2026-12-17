package com.ac.flow.task.dto;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;

/** 待办列表项（PLAN 3.3 第 33 号 / 3.4，字段名与前端 todo.js 一致）。 */
@Data
public class TaskBriefVO implements Serializable {

    private static final long serialVersionUID = 1L;

    @JsonSerialize(using = ToStringSerializer.class)
    private Long taskId;

    @JsonSerialize(using = ToStringSerializer.class)
    private Long instanceId;

    private String instanceNo;

    private String title;

    private String flowName;

    private String initiatorName;

    private String nodeName;

    private LocalDateTime startTime;

    private LocalDateTime dueTime;

    private Integer timeoutFlag;

    private Integer taskStatus;
}
