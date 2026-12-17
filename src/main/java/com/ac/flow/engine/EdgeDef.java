package com.ac.flow.engine;

import lombok.Data;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;

/** 连线定义（PLAN 5.2）：edgeType ∈ normal|condition|default。 */
@Data
public class EdgeDef implements Serializable {

    private static final long serialVersionUID = 1L;

    private String edgeType;

    private String from;

    private String to;

    private Integer priority;

    /** AND / OR。 */
    private String logic;

    private List<ConditionExpr> expressions = new ArrayList<ConditionExpr>();
}
