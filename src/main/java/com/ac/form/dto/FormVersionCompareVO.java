package com.ac.form.dto;

import com.ac.common.util.DefDiffUtils;
import lombok.Data;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;

/** 表单版本对比：GET /api/v1/forms/{id}/versions/compare?from=&to=。 */
@Data
public class FormVersionCompareVO implements Serializable {

    private static final long serialVersionUID = 1L;

    private Integer fromVersion;

    private Integer toVersion;

    private List<FieldChange> fieldChanges = new ArrayList<FieldChange>();

    private List<DefDiffUtils.FieldDiff> metaChanges = new ArrayList<DefDiffUtils.FieldDiff>();

    /** 字段变更：按 fieldKey 对齐。 */
    @Data
    public static class FieldChange implements Serializable {

        private static final long serialVersionUID = 1L;

        /** ADDED / REMOVED / CHANGED。 */
        private String changeType;

        private String fieldKey;

        private String label;

        private List<DefDiffUtils.FieldDiff> fields = new ArrayList<DefDiffUtils.FieldDiff>();
    }
}
