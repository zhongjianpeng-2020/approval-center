package com.ac.flow.task.dto;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;

/** 已办列表项（PLAN 3.3 第 34 号）。 */
@Data
public class DoneTaskVO implements Serializable {

    private static final long serialVersionUID = 1L;

    @JsonSerialize(using = ToStringSerializer.class)
    private Long taskId;

    @JsonSerialize(using = ToStringSerializer.class)
    private Long instanceId;

    private String instanceNo;

    private String title;

    private String flowName;

    private String nodeName;

    private Integer taskStatus;

    private String opinion;

    private LocalDateTime handleTime;
}
