package com.ac.flow.instance.dto;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import lombok.Data;

import java.io.Serializable;

/** 发起结果：{ instanceId, instanceNo, status }。 */
@Data
public class SubmitResp implements Serializable {

    private static final long serialVersionUID = 1L;

    @JsonSerialize(using = ToStringSerializer.class)
    private Long instanceId;

    private String instanceNo;

    private Integer status;

    public SubmitResp() {
    }

    public SubmitResp(Long instanceId, String instanceNo, Integer status) {
        this.instanceId = instanceId;
        this.instanceNo = instanceNo;
        this.status = status;
    }
}
