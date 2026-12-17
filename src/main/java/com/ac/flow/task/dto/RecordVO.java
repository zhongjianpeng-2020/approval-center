package com.ac.flow.task.dto;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;

/** 审批轨迹项（PLAN 3.4：recordId / nodeCode / nodeName / action / operatorId / operatorName / opinion / targetNodeCode / createTime）。 */
@Data
public class RecordVO implements Serializable {

    private static final long serialVersionUID = 1L;

    @JsonSerialize(using = ToStringSerializer.class)
    private Long recordId;

    private String nodeCode;

    private String nodeName;

    private String action;

    @JsonSerialize(using = ToStringSerializer.class)
    private Long operatorId;

    private String operatorName;

    private String opinion;

    private String targetNodeCode;

    private LocalDateTime createTime;
}
