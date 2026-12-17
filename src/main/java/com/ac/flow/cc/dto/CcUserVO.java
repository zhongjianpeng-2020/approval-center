package com.ac.flow.cc.dto;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;

/** 实例详情 ccUsers[]：{userId, userName, readFlag, createTime}。 */
@Data
public class CcUserVO implements Serializable {

    private static final long serialVersionUID = 1L;

    @JsonSerialize(using = ToStringSerializer.class)
    private Long userId;

    private String userName;

    /** 0 未读 1 已读。 */
    private Integer readFlag;

    private LocalDateTime createTime;
}
