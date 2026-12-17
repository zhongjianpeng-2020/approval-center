package com.ac.flow.timeout.dto;

import lombok.Data;

import java.io.Serializable;

/**
 * 超时扫描结果（POST /api/v1/tasks/timeout/scan 的 data）。
 * scanned=本轮扫描到的超时任务条数；reminded/autoApproved/transferred/skipped 为各动作命中条数。
 */
@Data
public class TimeoutScanResultVO implements Serializable {

    private static final long serialVersionUID = 1L;

    private int scanned;

    private int reminded;

    private int autoApproved;

    private int transferred;

    private int skipped;

    /** 本轮生效的自动动作：NONE / AUTO_APPROVE / TRANSFER_LEADER。 */
    private String action;
}
