package com.ac.flow.task.mapper;

import com.ac.flow.task.entity.FlowRecord;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * flow_record Mapper（只增不改）。
 */
@Mapper
public interface FlowRecordMapper extends BaseMapper<FlowRecord> {

    @Select("SELECT * FROM flow_record WHERE instance_id = #{instanceId} AND deleted = 0 "
            + "ORDER BY created_time ASC, id ASC")
    List<FlowRecord> selectByInstance(@Param("instanceId") Long instanceId);

    @Select("SELECT COUNT(*) FROM flow_record WHERE instance_id = #{instanceId} AND operator_id = #{operatorId} "
            + "AND deleted = 0")
    int countByOperator(@Param("instanceId") Long instanceId, @Param("operatorId") Long operatorId);

    /** 已完成审批节点集（退回目标校验用，PLAN 5.5）。 */
    @Select("SELECT DISTINCT node_code FROM flow_record WHERE instance_id = #{instanceId} "
            + "AND action = 'APPROVE' AND node_code IS NOT NULL AND deleted = 0")
    List<String> distinctApprovedNodeCodes(@Param("instanceId") Long instanceId);

    @Select("SELECT COUNT(*) FROM flow_record WHERE instance_id = #{instanceId} "
            + "AND action IN ('APPROVE', 'REJECT') AND deleted = 0")
    int countApprovedOrRejected(@Param("instanceId") Long instanceId);

    /** 某任务某动作的记录数：超时提醒按 task_id 去重，同一任务只写一条 REMIND。 */
    @Select("SELECT COUNT(*) FROM flow_record WHERE task_id = #{taskId} AND action = #{action} AND deleted = 0")
    int countByTaskAndAction(@Param("taskId") Long taskId, @Param("action") String action);

    /** 该实例最近一条催办（URGE）记录：催办限频以它的 created_time 为最近一次催办时间。 */
    @Select("SELECT * FROM flow_record WHERE instance_id = #{instanceId} AND action = 'URGE' AND deleted = 0 "
            + "ORDER BY created_time DESC, id DESC LIMIT 1")
    FlowRecord selectLatestUrge(@Param("instanceId") Long instanceId);
}
