package com.ac.flow.task.dto;

import lombok.Data;

import java.io.Serializable;

/** 同意 / 拒绝请求（PLAN 3.3 第 36-37 号）：opinion 必填 ≤500 字。 */
@Data
public class ApproveReq implements Serializable {

    private static final long serialVersionUID = 1L;

    private String opinion;
}
