package com.ac.flow.task.dto;

import lombok.Data;

import java.io.Serializable;

/** 退回请求（PLAN 3.3 第 38 号）：opinion + targetNodeCode。 */
@Data
public class ReturnReq implements Serializable {

    private static final long serialVersionUID = 1L;

    private String opinion;

    private String targetNodeCode;
}
