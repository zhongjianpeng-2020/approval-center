package com.ac.open.dto;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import lombok.Data;

import java.io.Serializable;

/** 当前处理人：userId 序列化为字符串，避免雪花 id 在前端丢精度。 */
@Data
public class OpenAssigneeVO implements Serializable {

    private static final long serialVersionUID = 1L;

    @JsonSerialize(using = ToStringSerializer.class)
    private Long userId;

    private String userName;

    public OpenAssigneeVO() {
    }

    public OpenAssigneeVO(Long userId, String userName) {
        this.userId = userId;
        this.userName = userName;
    }
}
