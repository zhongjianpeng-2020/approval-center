package com.ac.flow.engine;

import lombok.Data;

import java.io.Serializable;

/** 条件表达式（PLAN 5.2）：{ field, operator, value }。 */
@Data
public class ConditionExpr implements Serializable {

    private static final long serialVersionUID = 1L;

    private String field;

    private String operator;

    /** IN 时为数组，其余为标量或字符串。 */
    private Object value;
}
