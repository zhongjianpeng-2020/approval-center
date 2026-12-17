package com.ac.flow.instance.dto;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;

/** 实例摘要（我发起的列表项 / 详情里的 instance 节点）。 */
@Data
public class InstanceVO implements Serializable {

    private static final long serialVersionUID = 1L;

    @JsonSerialize(using = ToStringSerializer.class)
    private Long id;

    private String instanceNo;

    private String title;

    private String flowCode;

    private String flowName;

    private Integer flowVersion;

    private String formCode;

    private Integer formVersion;

    private Integer status;

    @JsonSerialize(using = ToStringSerializer.class)
    private Long initiatorId;

    private String initiatorName;

    @JsonSerialize(using = ToStringSerializer.class)
    private Long deptId;

    private String deptName;

    private String currentNodeCode;

    private String currentNodeName;

    private LocalDateTime startTime;

    private LocalDateTime endTime;

    private Integer durationSeconds;
}
