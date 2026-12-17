package com.ac.flow.task.service;

import com.ac.flow.task.dto.RecordVO;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 审批记录服务（flow_record 只增不改）。
 */
public interface RecordService {

    /** 写一条轨迹；opinion 超过 500 字自动截断。 */
    void write(Long instanceId, Long taskId, String nodeCode, String nodeName, String action,
               Long operatorId, String operatorName, String opinion, String targetNodeCode);

    /** 轨迹按 created_time 升序（详情时间线）。 */
    List<RecordVO> listByInstance(Long instanceId);

    /** 该实例中该用户是否作为处理人出现过（参与人鉴权）。 */
    int countByOperator(Long instanceId, Long operatorId);

    /** 已完成审批节点集（退回目标校验）。 */
    List<String> completedApprovalNodes(Long instanceId);

    /** 是否已存在 APPROVE/REJECT 记录（撤回前置条件）。 */
    boolean hasApproveOrReject(Long instanceId);

    /** 该实例最近一次催办（action=URGE）记录的时间；从未催办返回 null（催办限频用）。 */
    LocalDateTime latestUrgeTime(Long instanceId);
}
