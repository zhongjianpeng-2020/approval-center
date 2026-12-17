package com.ac.flow.instance.dto;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 「我发起的」列表项（P0-1）。
 *
 * <p>列表只做投影查询：仅取 id / instanceNo / title / flowName / status / initiatorName /
 * deptName / currentNodeName / startTime / endTime / durationSeconds，
 * 不再把 form_data_json、form_schema_json（每行 1.5~2 KB 的快照）与流程 node_json 带进列表。</p>
 *
 * <p>canWithdraw：与详情接口同口径（发起人本人 + status=1 + 第一个审批节点尚未被处理 +
 * 流程 allow_withdraw 非 0），由 SQL 一次算出（列表即「我发起的」，发起人恒为当前用户）。</p>
 */
@Data
public class InstanceMineVO implements Serializable {

    private static final long serialVersionUID = 1L;

    @JsonSerialize(using = ToStringSerializer.class)
    private Long id;

    private String instanceNo;

    private String title;

    private String flowName;

    private Integer status;

    private String initiatorName;

    private String deptName;

    private String currentNodeName;

    private LocalDateTime startTime;

    private LocalDateTime endTime;

    private Integer durationSeconds;

    /** 是否可撤回：详情接口 canWithdraw 的同口径判定，前端 mine.js 据此显示「撤回」按钮。 */
    private boolean canWithdraw;
}
