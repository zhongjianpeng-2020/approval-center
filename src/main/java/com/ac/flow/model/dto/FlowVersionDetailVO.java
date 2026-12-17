package com.ac.flow.model.dto;

import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;

/** 流程版本详情：GET /api/v1/flows/{id}/versions/{versionNo}。 */
@Data
public class FlowVersionDetailVO implements Serializable {

    private static final long serialVersionUID = 1L;

    private Integer versionNo;

    private String flowName;

    private String category;

    private String formCode;

    private String nodeJson;

    private String remark;

    /** 发布人 id 的字符串形式（契约要求字符串）。 */
    private String publishedBy;

    private String publishedByName;

    private LocalDateTime publishTime;
}
