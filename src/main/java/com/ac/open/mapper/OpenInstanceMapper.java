package com.ac.open.mapper;

import com.ac.flow.instance.entity.FlowInstance;
import com.ac.flow.task.entity.FlowTask;
import com.ac.open.entity.OpenInstance;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * open_instance Mapper：幂等映射 + 实例归属查询；同时提供只读查询 flow_instance / flow_task
 * 的 SQL，避免 open 包反向依赖 flow 包的 Service。
 */
@Mapper
public interface OpenInstanceMapper extends BaseMapper<OpenInstance> {

    @Select("SELECT * FROM open_instance WHERE app_key = #{appKey} AND idempotency_key = #{idempotencyKey} "
            + "AND deleted = 0 LIMIT 1")
    OpenInstance selectByAppKeyAndKey(@Param("appKey") String appKey,
                                      @Param("idempotencyKey") String idempotencyKey);

    @Select("SELECT * FROM open_instance WHERE instance_id = #{instanceId} AND deleted = 0 LIMIT 1")
    OpenInstance selectByInstanceId(@Param("instanceId") Long instanceId);

    @Select("SELECT * FROM open_instance WHERE app_key = #{appKey} AND instance_no = #{instanceNo} "
            + "AND deleted = 0 LIMIT 1")
    OpenInstance selectByAppKeyAndInstanceNo(@Param("appKey") String appKey,
                                             @Param("instanceNo") String instanceNo);

    /** 物理删除：逻辑删除仍占用 (app_key, idempotency_key) 唯一键，会让幂等键永久不可复用。 */
    @Delete("DELETE FROM open_instance WHERE id = #{id}")
    int physicalDelete(@Param("id") Long id);

    @Select("SELECT * FROM flow_instance WHERE instance_no = #{instanceNo} AND deleted = 0 LIMIT 1")
    FlowInstance selectFlowInstanceByNo(@Param("instanceNo") String instanceNo);

    @Select("SELECT * FROM flow_instance WHERE id = #{id} AND deleted = 0 LIMIT 1")
    FlowInstance selectFlowInstanceById(@Param("id") Long id);

    @Select("SELECT * FROM flow_task WHERE instance_id = #{instanceId} AND task_status = 0 AND deleted = 0 "
            + "ORDER BY sort_no ASC, id ASC")
    List<FlowTask> selectPendingTasks(@Param("instanceId") Long instanceId);
}
