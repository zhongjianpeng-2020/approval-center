package com.ac.flow.task.dto;

import lombok.Data;

import java.io.Serializable;

/** 转办请求（POST /api/v1/tasks/{id}/transfer）：assigneeId 新处理人；opinion 备注（可空，≤500 字）。 */
@Data
public class TransferReq implements Serializable {

    private static final long serialVersionUID = 1L;

    /** 新处理人 id；JSON 里传字符串也能被 Jackson 转成 Long。 */
    private Long assigneeId;

    private String opinion;
}