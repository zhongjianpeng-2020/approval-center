package com.ac.open.dto;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import lombok.Data;

import java.io.Serializable;

/** 发起结果：{instanceId, instanceNo, status}（与站内 /api/v1/instances 的 SubmitResp 语义一致）。 */
@Data
public class OpenInstanceCreateResp implements Serializable {

    private static final long serialVersionUID = 1L;

    @JsonSerialize(using = ToStringSerializer.class)
    private Long instanceId;

    private String instanceNo;

    private Integer status;

    public OpenInstanceCreateResp() {
    }

    public OpenInstanceCreateResp(Long instanceId, String instanceNo, Integer status) {
        this.instanceId = instanceId;
        this.instanceNo = instanceNo;
        this.status = status;
    }
}
