package com.ac.flow.instance.dto;

import lombok.Data;

import java.io.Serializable;

/** 终止实例请求（PLAN 3.3 第 32 号）：reason 存进 TERMINATE 记录的 opinion。 */
@Data
public class TerminateReq implements Serializable {

    private static final long serialVersionUID = 1L;

    private String reason;
}
