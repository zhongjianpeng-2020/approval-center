package com.ac.flow.task.dto;

import lombok.Data;

import java.io.Serializable;
import java.util.List;

/**
 * 加签请求（POST /api/v1/tasks/{id}/add-sign）：
 * assigneeIds 加签人（非空、不含本人）；signType BEFORE 前加签 / AFTER 后加签（缺省按 AFTER）；
 * opinion 备注（可空，≤500 字）。
 * BEFORE：先为每位加签人建 status=0 任务，本人任务置 6（等待），全部前加签处理完后本人任务恢复 0。
 */
@Data
public class AddSignReq implements Serializable {

    private static final long serialVersionUID = 1L;

    private List<Long> assigneeIds;

    private String signType;

    private String opinion;
}