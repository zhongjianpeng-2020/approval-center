package com.ac.flow.draft.dto;

import lombok.Data;

import java.io.Serializable;

/** 草稿列表查询：keyword 模糊匹配 title / flowName。 */
@Data
public class DraftQuery implements Serializable {

    private static final long serialVersionUID = 1L;

    private Long pageNum;

    private Long pageSize;

    private String keyword;
}
