package com.ac.flow.task.mapper;

import com.ac.flow.task.dto.DoneTaskVO;
import com.ac.flow.task.dto.TaskBriefVO;
import com.ac.flow.task.entity.FlowTask;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.List;

/**
 * flow_task Mapper：单表 CRUD + 条件更新（防并发双处理）+ 待办/已办只读连表查询。
 */
@Mapper
public interface FlowTaskMapper extends BaseMapper<FlowTask> {

    @Select("SELECT * FROM flow_task WHERE instance_id = #{instanceId} AND deleted = 0 ORDER BY sort_no ASC, id ASC")
    List<FlowTask> selectByInstance(@Param("instanceId") Long instanceId);

    @Select("SELECT * FROM flow_task WHERE instance_id = #{instanceId} AND node_code = #{nodeCode} "
            + "AND deleted = 0 ORDER BY sort_no ASC, id ASC")
    List<FlowTask> selectByInstanceAndNode(@Param("instanceId") Long instanceId, @Param("nodeCode") String nodeCode);

    @Select("SELECT COUNT(*) FROM flow_task WHERE instance_id = #{instanceId} AND assignee_id = #{assigneeId} "
            + "AND deleted = 0")
    int countByInstanceAndAssignee(@Param("instanceId") Long instanceId, @Param("assigneeId") Long assigneeId);

    @Select("SELECT COUNT(*) FROM flow_task WHERE instance_id = #{instanceId} AND node_code = #{nodeCode} "
            + "AND task_status = 0 AND deleted = 0")
    int countPendingAtNode(@Param("instanceId") Long instanceId, @Param("nodeCode") String nodeCode);

    /**
     * 该节点「加签待办」数：task_status=0 且 source_type=2（ADD_SIGN）。
     * 后加签的节点完成判定口径之一：主任务同意后若这里还有数，节点就不能推进。
     */
    @Select("SELECT COUNT(*) FROM flow_task WHERE instance_id = #{instanceId} AND node_code = #{nodeCode} "
            + "AND (source_type = 2 OR (source_type = 3 AND sign_type IS NOT NULL)) "
            + "AND task_status = 0 AND deleted = 0")
    int countPendingAddSignAtNode(@Param("instanceId") Long instanceId, @Param("nodeCode") String nodeCode);

    /**
     * 该节点「等待中」任务数：task_status=6（前加签后本人任务进入等待态）。
     * 节点完成判定必须同时要求「无待办 + 无等待」，否则前加签期间会提前推进。
     */
    @Select("SELECT COUNT(*) FROM flow_task WHERE instance_id = #{instanceId} AND node_code = #{nodeCode} "
            + "AND task_status = 6 AND deleted = 0")
    int countWaitingAtNode(@Param("instanceId") Long instanceId, @Param("nodeCode") String nodeCode);

    /** 本人任务置为等待态（前加签）：条件更新，影响 0 行说明任务已被处理/已转办。 */
    @Update("UPDATE flow_task SET task_status = 6, version_no = version_no + 1, updated_time = CURRENT_TIMESTAMP "
            + "WHERE id = #{id} AND task_status = 0")
    int markWaiting(@Param("id") Long id);

    /** 前加签全部处理完：本人任务从等待态恢复为待办（6 → 0）。 */
    @Update("UPDATE flow_task SET task_status = 0, version_no = version_no + 1, updated_time = CURRENT_TIMESTAMP "
            + "WHERE id = #{id} AND task_status = 6")
    int restoreWaitingTask(@Param("id") Long id);

    /**
     * 该父任务下仍在处理的前加签子任务数（sign_type=BEFORE、status=0）。
     * 归零才把父任务从 6 恢复为 0；转办的加签件继承 sign_type，因此同样计入。
     */
    @Select("SELECT COUNT(*) FROM flow_task WHERE instance_id = #{instanceId} AND node_code = #{nodeCode} "
            + "AND source_task_id = #{parentTaskId} AND sign_type = 'BEFORE' AND task_status = 0 AND deleted = 0")
    int countPendingBeforeSignChildren(@Param("instanceId") Long instanceId, @Param("nodeCode") String nodeCode,
                                       @Param("parentTaskId") Long parentTaskId);

    /** 该节点下某人是否已有任务（任意状态、未删除）：后加签「每人只加一次」的判定。 */
    @Select("SELECT COUNT(*) FROM flow_task WHERE instance_id = #{instanceId} AND node_code = #{nodeCode} "
            + "AND assignee_id = #{assigneeId} AND deleted = 0")
    int countByInstanceNodeAssignee(@Param("instanceId") Long instanceId, @Param("nodeCode") String nodeCode,
                                   @Param("assigneeId") Long assigneeId);

    /**
     * 或签同意时失效同节点其它待处理任务，但保留 source_type=2 的加签待办。
     * 若沿用 invalidatePendingAtNode，后加签人先于主处理人处理会把主任务置为失效、流程提前推进。
     */
    @Update("UPDATE flow_task SET task_status = 5, version_no = version_no + 1, updated_time = CURRENT_TIMESTAMP "
            + "WHERE instance_id = #{instanceId} AND node_code = #{nodeCode} "
            + "AND NOT (source_type = 2 OR (source_type = 3 AND sign_type IS NOT NULL)) "
            + "AND task_status = 0 AND deleted = 0")
    int invalidatePendingNormalAtNode(@Param("instanceId") Long instanceId, @Param("nodeCode") String nodeCode);

    @Select("SELECT COUNT(*) FROM flow_task WHERE assignee_id = #{assigneeId} AND task_status = 0 AND deleted = 0")
    int countTodo(@Param("assigneeId") Long assigneeId);

    /**
     * 超时扫描分批（需求 4.6.5）：task_status=0 且 due_time 已过，按 id 游标升序取，每批最多 limit 条。
     * id 游标（而非 offset）保证 NONE 动作（任务仍为待处理）不会在同一轮被重复取到。
     */
    @Select("SELECT * FROM flow_task WHERE task_status = 0 AND deleted = 0 AND due_time IS NOT NULL "
            + "AND due_time < #{now} AND id > #{afterId} ORDER BY id ASC LIMIT #{limit}")
    List<FlowTask> selectTimeoutBatch(@Param("now") LocalDateTime now, @Param("afterId") Long afterId,
                                      @Param("limit") int limit);

    /** 标记超时（条件更新：任务已被处理则影响 0 行，调用方忽略即可）。 */
    @Update("UPDATE flow_task SET timeout_flag = 1, version_no = version_no + 1, updated_time = CURRENT_TIMESTAMP "
            + "WHERE id = #{id} AND task_status = 0")
    int markTimeoutFlag(@Param("id") Long id);

    /** 条件更新：只有待处理任务才能被处理，影响 0 行即 61004。 */
    @Update("UPDATE flow_task SET task_status = #{taskStatus}, handle_time = #{handleTime}, opinion = #{opinion}, "
            + "version_no = version_no + 1, updated_time = CURRENT_TIMESTAMP, updated_by = #{operatorId} "
            + "WHERE id = #{id} AND task_status = 0")
    int handleTask(@Param("id") Long id, @Param("taskStatus") Integer taskStatus,
                   @Param("handleTime") LocalDateTime handleTime, @Param("opinion") String opinion,
                   @Param("operatorId") Long operatorId);

    /**
     * 或签 / 退回 / 拒绝时失效同节点其他待处理任务。
     * 同时清掉 6（前加签等待态）：节点被退回/重开时，等待中的父任务不能留成孤儿。
     */
    @Update("UPDATE flow_task SET task_status = 5, version_no = version_no + 1, updated_time = CURRENT_TIMESTAMP "
            + "WHERE instance_id = #{instanceId} AND node_code = #{nodeCode} AND task_status IN (0, 6) AND deleted = 0")
    int invalidatePendingAtNode(@Param("instanceId") Long instanceId, @Param("nodeCode") String nodeCode);

    /** 拒绝 / 撤回 / 终止时失效该实例全部待处理与等待中任务（0 待处理 + 6 前加签等待）。 */
    @Update("UPDATE flow_task SET task_status = 5, version_no = version_no + 1, updated_time = CURRENT_TIMESTAMP "
            + "WHERE instance_id = #{instanceId} AND task_status IN (0, 6) AND deleted = 0")
    int invalidatePendingByInstance(@Param("instanceId") Long instanceId);

    /**
     * 待办计数（P0-1）：只数 flow_task，走 (assignee_id, task_status) 索引，不再每请求做 flow_task ⋈ flow_instance 的全量连表计数。
     * 口径说明：V1 没有删除审批单的入口（flow_instance.deleted 恒 0），列表仍带 i.deleted = 0；
     * 若将来引入实例逻辑删除，需同步给 flow_task 打 deleted，或把本计数改回 EXISTS 子查询。
     */
    @Select("<script>"
            + "SELECT COUNT(*) FROM flow_task t WHERE t.deleted = 0 AND t.assignee_id = #{assigneeId} AND t.task_status = 0 "
            + "<if test=\"timeoutOnly != null and timeoutOnly == 1\"> AND t.due_time IS NOT NULL AND t.due_time &lt; CURRENT_TIMESTAMP</if>"
            + "<if test=\"flowCode != null\"> AND EXISTS (SELECT 1 FROM flow_instance i WHERE i.id = t.instance_id "
            + "AND i.deleted = 0 AND i.flow_code = #{flowCode})</if>"
            + "<if test=\"kw != null\"> AND EXISTS (SELECT 1 FROM flow_instance i WHERE i.id = t.instance_id "
            + "AND i.deleted = 0 AND (i.title LIKE #{kw} OR i.instance_no LIKE #{kw}))</if>"
            + "</script>")
    long countTodoPage(@Param("assigneeId") Long assigneeId, @Param("flowCode") String flowCode,
                       @Param("kw") String kw, @Param("timeoutOnly") Integer timeoutOnly);

    /** 待办列表：带 LIMIT/OFFSET，先按索引顺序取页内行，再回表连 flow_instance 取展示字段。 */
    @Select("<script>"
            + "SELECT t.id AS task_id, t.instance_id AS instance_id, t.instance_no AS instance_no, "
            + "i.title AS title, i.flow_name AS flow_name, i.initiator_name AS initiator_name, "
            + "t.node_name AS node_name, i.start_time AS start_time, t.due_time AS due_time, "
            + "t.task_status AS task_status, "
            + "CASE WHEN t.due_time IS NOT NULL AND t.due_time &lt; CURRENT_TIMESTAMP THEN 1 ELSE 0 END AS timeout_flag "
            + "FROM flow_task t INNER JOIN flow_instance i ON i.id = t.instance_id "
            + "WHERE t.deleted = 0 AND i.deleted = 0 AND t.assignee_id = #{assigneeId} AND t.task_status = 0 "
            + "<if test=\"flowCode != null\"> AND i.flow_code = #{flowCode}</if>"
            + "<if test=\"kw != null\"> AND (i.title LIKE #{kw} OR i.instance_no LIKE #{kw})</if>"
            + "<if test=\"timeoutOnly != null and timeoutOnly == 1\"> AND t.due_time IS NOT NULL AND t.due_time &lt; CURRENT_TIMESTAMP</if>"
            + " ORDER BY t.create_time DESC, t.id DESC LIMIT #{limit} OFFSET #{offset}"
            + "</script>")
    List<TaskBriefVO> pageTodoList(@Param("assigneeId") Long assigneeId, @Param("flowCode") String flowCode,
                                   @Param("kw") String kw, @Param("timeoutOnly") Integer timeoutOnly,
                                   @Param("limit") long limit, @Param("offset") long offset);

    @Select("<script>"
            + "SELECT t.id AS task_id, t.instance_id AS instance_id, t.instance_no AS instance_no, "
            + "i.title AS title, i.flow_name AS flow_name, t.node_name AS node_name, "
            + "t.task_status AS task_status, t.opinion AS opinion, t.handle_time AS handle_time "
            + "FROM flow_task t INNER JOIN flow_instance i ON i.id = t.instance_id "
            // t.task_status NOT IN (0, 6)：6 是前加签等待态，本人尚未处理，不能出现在「已办」
            + "WHERE t.deleted = 0 AND i.deleted = 0 AND t.assignee_id = #{assigneeId} AND t.task_status NOT IN (0, 6) "
            + "<if test=\"flowCode != null and flowCode != ''\"> AND i.flow_code = #{flowCode}</if>"
            + "<if test=\"kw != null and kw != ''\"> AND (i.title LIKE #{kw} OR i.instance_no LIKE #{kw})</if>"
            + "<if test=\"startTime != null\"> AND t.handle_time &gt;= #{startTime}</if>"
            + "<if test=\"endTime != null\"> AND t.handle_time &lt; #{endTime}</if>"
            + " ORDER BY t.handle_time DESC, t.id DESC"
            + "</script>")
    IPage<DoneTaskVO> pageDone(Page<DoneTaskVO> page, @Param("assigneeId") Long assigneeId,
                               @Param("flowCode") String flowCode, @Param("kw") String kw,
                               @Param("startTime") LocalDateTime startTime,
                               @Param("endTime") LocalDateTime endTime);
}
