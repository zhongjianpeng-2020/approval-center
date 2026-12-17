package com.ac.flow.cc.dto;

import lombok.Data;

import java.io.Serializable;

/** 我的抄送查询条件：pageNum / pageSize / keyword（标题或单号模糊）。 */
@Data
public class CcQuery implements Serializable {

    private static final long serialVersionUID = 1L;

    private Long pageNum;

    private Long pageSize;

    private String keyword;
}
