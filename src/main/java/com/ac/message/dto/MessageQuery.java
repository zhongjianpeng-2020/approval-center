package com.ac.message.dto;

import lombok.Data;

import java.io.Serializable;

/** 消息列表查询条件（GET /api/v1/messages）：pageNum / pageSize / msgType / readFlag / keyword。 */
@Data
public class MessageQuery implements Serializable {

    private static final long serialVersionUID = 1L;

    private Long pageNum;

    private Long pageSize;

    /** TODO / RESULT / CC / URGE / SYSTEM，空 = 不限。 */
    private String msgType;

    /** 0 未读 1 已读，空 = 不限。 */
    private Integer readFlag;

    /** 模糊匹配 title / content。 */
    private String keyword;
}
