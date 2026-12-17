package com.ac.flow.model.dto;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;

/** 流程模型列表/详情返回（PLAN 3.3 第 20-21 号）。 */
@Data
public class FlowModelVO implements Serializable {

    private static final long serialVersionUID = 1L;

    @JsonSerialize(using = ToStringSerializer.class)
    private Long id;

    private String flowCode;

    private String flowName;

    private String category;

    private String formCode;

    private String formName;

    private Integer versionNo;

    private Integer status;

    /** 详情返回原文；列表为 null。 */
    private String nodeJson;

    private Integer allowWithdraw;

    private String remark;

    private LocalDateTime updatedTime;
}
