package com.ac.flow.draft.dto;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;
import java.util.Map;

/** 草稿详情：formData 反序列化为对象返回。 */
@Data
public class DraftVO implements Serializable {

    private static final long serialVersionUID = 1L;

    @JsonSerialize(using = ToStringSerializer.class)
    private Long id;

    private String flowCode;

    private String flowName;

    private String formCode;

    private String title;

    private Map<String, Object> formData;

    private LocalDateTime createTime;

    private LocalDateTime updateTime;
}
