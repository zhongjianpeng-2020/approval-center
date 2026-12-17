package com.ac.flow.instance.dto;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 全量审批查询列表项（P1 FR-RPT-02）：管理员/审计视角的跨部门审批查询结果。
 * 只返回摘要字段，不带表单与流程快照大字段；id / initiatorId / deptId 以字符串输出避免前端精度丢失。
 */
@Data
public class InstanceAdminVO implements Serializable {

    private static final long serialVersionUID = 1L;

    @JsonSerialize(using = ToStringSerializer.class)
    private Long id;

    private String instanceNo;

    private String title;

    private String flowCode;

    private String flowName;

    @JsonSerialize(using = ToStringSerializer.class)
    private Long initiatorId;

    private String initiatorName;

    @JsonSerialize(using = ToStringSerializer.class)
    private Long deptId;

    private String deptName;

    private Integer status;

    private String currentNodeCode;

    private String currentNodeName;

    private LocalDateTime startTime;

    private LocalDateTime endTime;

    private Integer durationSeconds;
}
