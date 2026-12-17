package com.ac.flow.instance.dto;

import lombok.Data;

import java.io.Serializable;

/**
 * 全量审批查询条件（P1 FR-RPT-02，管理员/审计视角）：
 * keyword 模糊匹配 instance_no / title；flowCode 精确；status 精确（1 审批中 2 已通过 3 已拒绝 4 已撤销 5 已终止）；
 * deptId 按发起部门；startTime / endTime 按发起时间（支持 yyyy-MM-dd 或 yyyy-MM-dd HH:mm:ss，仅日期时 end 取当日 23:59:59）。
 * 导出复用同一条件（忽略 pageNum / pageSize）。
 */
@Data
public class InstanceAdminQuery implements Serializable {

    private static final long serialVersionUID = 1L;

    private Long pageNum;

    private Long pageSize;

    private String keyword;

    private String flowCode;

    /** 单个精确状态值（"1".."5"）；不用逗号分隔。 */
    private String status;

    /** 发起部门 id（字符串接收，服务层解析校验后转 40001）。 */
    private String deptId;

    private String startTime;

    private String endTime;
}
