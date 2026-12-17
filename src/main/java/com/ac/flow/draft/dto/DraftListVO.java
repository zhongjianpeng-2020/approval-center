package com.ac.flow.draft.dto;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;

/** 草稿列表项：不返回 formData 大字段。 */
@Data
public class DraftListVO implements Serializable {

    private static final long serialVersionUID = 1L;

    @JsonSerialize(using = ToStringSerializer.class)
    private Long id;

    private String flowCode;

    private String flowName;

    private String formCode;

    private String title;

    private LocalDateTime createTime;

    private LocalDateTime updateTime;
}
