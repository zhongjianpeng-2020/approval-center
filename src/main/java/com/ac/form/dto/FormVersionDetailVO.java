package com.ac.form.dto;

import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;

/** 表单版本详情：GET /api/v1/forms/{id}/versions/{versionNo}。 */
@Data
public class FormVersionDetailVO implements Serializable {

    private static final long serialVersionUID = 1L;

    private Integer versionNo;

    private String formName;

    private String schemaJson;

    private String remark;

    private String publishedByName;

    private LocalDateTime publishTime;
}
