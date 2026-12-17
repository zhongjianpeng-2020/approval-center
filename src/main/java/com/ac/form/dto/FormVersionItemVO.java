package com.ac.form.dto;

import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;

/** 表单版本列表项：GET /api/v1/forms/{id}/versions。 */
@Data
public class FormVersionItemVO implements Serializable {

    private static final long serialVersionUID = 1L;

    private Integer versionNo;

    private String formName;

    private String remark;

    private String publishedByName;

    private LocalDateTime publishTime;

    /** true 当 versionNo == form_def.version_no。 */
    private Boolean current;
}
