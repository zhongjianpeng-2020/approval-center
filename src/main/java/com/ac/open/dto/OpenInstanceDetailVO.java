package com.ac.open.dto;

import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 第三方查询实例：{instanceNo, title, flowName, status, currentNodeName,
 * initiatorName, startTime, endTime, currentAssignees[]}。
 */
@Data
public class OpenInstanceDetailVO implements Serializable {

    private static final long serialVersionUID = 1L;

    private String instanceNo;

    private String title;

    private String flowName;

    private Integer status;

    private String currentNodeName;

    private String initiatorName;

    private LocalDateTime startTime;

    private LocalDateTime endTime;

    private List<OpenAssigneeVO> currentAssignees = new ArrayList<OpenAssigneeVO>();
}
