package com.ac.form.dto;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;

/** 表单列表/详情返回（PLAN 3.3 第 15-16 号，id 序列化为字符串避免前端精度丢失）。 */
@Data
public class FormVO implements Serializable {

    private static final long serialVersionUID = 1L;

    @JsonSerialize(using = ToStringSerializer.class)
    private Long id;

    private String formCode;

    private String formName;

    private Integer versionNo;

    private Integer status;

    /** 详情返回原文；列表为 null（列表只给 fieldCount）。 */
    private String schemaJson;

    private Integer fieldCount;

    private String remark;

    private LocalDateTime updatedTime;
}
