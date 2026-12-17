package com.ac.flow.instance.dto;

import lombok.Data;

import java.io.Serializable;

/** 可退回节点（PLAN 3.3 第 30 号）：{ nodeCode, nodeName }。 */
@Data
public class ReturnableNodeVO implements Serializable {

    private static final long serialVersionUID = 1L;

    private String nodeCode;

    private String nodeName;

    public ReturnableNodeVO() {
    }

    public ReturnableNodeVO(String nodeCode, String nodeName) {
        this.nodeCode = nodeCode;
        this.nodeName = nodeName;
    }
}
