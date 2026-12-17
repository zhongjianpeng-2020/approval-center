package com.ac.flow.model.dto;

import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;

/** 流程版本列表项：GET /api/v1/flows/{id}/versions。 */
@Data
public class FlowVersionItemVO implements Serializable {

    private static final long serialVersionUID = 1L;

    private Integer versionNo;

    private String flowName;

    private String formCode;

    private String remark;

    /** 发布人 id 的字符串形式（契约要求字符串）。 */
    private String publishedBy;

    private String publishedByName;

    private LocalDateTime publishTime;

    /** true 当 versionNo == flow_model.version_no。 */
    private Boolean current;
}
