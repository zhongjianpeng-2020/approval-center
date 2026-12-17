package com.ac.flow.task.dto;

import lombok.Data;

import java.io.Serializable;

/** 待办角标：{ todoCount }（PLAN 3.3 第 35 号）。 */
@Data
public class TaskCountVO implements Serializable {

    private static final long serialVersionUID = 1L;

    private Integer todoCount;

    public TaskCountVO() {
    }

    public TaskCountVO(Integer todoCount) {
        this.todoCount = todoCount;
    }
}
