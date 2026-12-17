package com.ac.flow.task.dto;

import lombok.Data;

import java.io.Serializable;

/** 待办/已办查询条件（PLAN 3.3 第 33-34 号）。 */
@Data
public class TaskQuery implements Serializable {

    private static final long serialVersionUID = 1L;

    private Long pageNum;

    private Long pageSize;

    private String flowCode;

    private String keyword;

    /** 1 只看超时。 */
    private Integer timeoutOnly;

    /** 已办过滤：处理时间起（yyyy-MM-dd，含当日），仅 /tasks/done 生效；不传则不过滤。 */
    private String startTime;

    /** 已办过滤：处理时间止（yyyy-MM-dd，含当日），仅 /tasks/done 生效；不传则不过滤。 */
    private String endTime;
}
