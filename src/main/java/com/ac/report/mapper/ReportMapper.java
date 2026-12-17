package com.ac.report.mapper;

import com.ac.report.dto.ReportByDeptVO;
import com.ac.report.dto.ReportByFlowVO;
import com.ac.report.dto.ReportByUserVO;
import com.ac.report.dto.ReportClosedStatRow;
import com.ac.report.dto.ReportNodeCostVO;
import com.ac.report.dto.ReportTrendRow;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 统计报表只读聚合 Mapper（需求 4.9.3）。
 *
 * <p>设计约束：</p>
 * 1) V1 不建统计宽表，直接对明细表做聚合；每个接口的查询次数固定且很少（overview 5 次小查询、
 *    by-dept 2 次聚合），不存在按行 / 按部门逐个查询的 N+1；
 * 2) 过滤条件优先落在索引列上：flow_instance 走 (start_time / end_time, status)，
 *    flow_task 走 (assignee_id, task_status, create_time) 与 (instance_id) 前缀列；
 * 3) 时间区间向上一律半开区间 [startTime, endTime)，由服务层按「日期 + 1 天」的上界算出，
 *    避免 BETWEEN 双闭区间在日边界重复计数；
 * 4) 时间差统一用 TIMESTAMPDIFF(SECOND, ...)（H2 MODE=MySQL 与 MySQL 8 均支持）；
 *    按日聚合统一用 CAST(ts AS DATE)，两侧同义，不需要方言分支；
 * 5) 数据权限（需求 9.2）：6 个报表接口都接受可选的范围过滤参数 scopeUserId / scopeDeptIds。
 *    scopeUserId 为 null 表示当前用户是 ALL（管理员 / 任一角色 data_scope=1），不加任何范围条件；
 *    非 null 时附加「实例发起人 = 当前用户，或实例所属部门 ∈ scopeDeptIds」——scopeDeptIds 为空
 *    （仅本人 / 自定义部门为空）时只保留发起人条件。任务维度的聚合通过 INNER JOIN flow_instance
 *    取实例的发起人与部门；过滤参数为空时 SQL 与改造前完全一致。
 */
@Mapper
public interface ReportMapper {

    /** 概览-今日发起：flow_instance.start_time 落在 [startTime, endTime)。 */
    @Select("<script>SELECT COUNT(*) FROM flow_instance i WHERE i.deleted = 0 "
            + "AND i.start_time &gt;= #{startTime} AND i.start_time &lt; #{endTime}"
            + "<if test='scopeUserId != null'> AND (i.initiator_id = #{scopeUserId}"
            + "<if test='scopeDeptIds != null and scopeDeptIds.size() > 0'> OR i.dept_id IN "
            + "<foreach collection='scopeDeptIds' item='sd' open='(' separator=',' close=')'>#{sd}</foreach></if>"
            + ")</if></script>")
    long countStarted(@Param("startTime") LocalDateTime startTime, @Param("endTime") LocalDateTime endTime,
                      @Param("scopeUserId") Long scopeUserId, @Param("scopeDeptIds") List<Long> scopeDeptIds);

    /** 概览-当前待办：只数 flow_task（全局待办，不做连表；数据范围通过实例的发起人/部门过滤）。 */
    @Select("<script>SELECT COUNT(*) FROM flow_task t INNER JOIN flow_instance i ON i.id = t.instance_id "
            + "WHERE t.deleted = 0 AND t.task_status = 0"
            + "<if test='scopeUserId != null'> AND (i.initiator_id = #{scopeUserId}"
            + "<if test='scopeDeptIds != null and scopeDeptIds.size() > 0'> OR i.dept_id IN "
            + "<foreach collection='scopeDeptIds' item='sd' open='(' separator=',' close=')'>#{sd}</foreach></if>"
            + ")</if></script>")
    long countTodo(@Param("scopeUserId") Long scopeUserId, @Param("scopeDeptIds") List<Long> scopeDeptIds);

    /** 概览-今日已办：handle_time 落在 [startTime, endTime)，且任务已被处理（1/2/3/4）。 */
    @Select("<script>SELECT COUNT(*) FROM flow_task t INNER JOIN flow_instance i ON i.id = t.instance_id "
            + "WHERE t.deleted = 0 AND t.task_status IN (1, 2, 3, 4) "
            + "AND t.handle_time &gt;= #{startTime} AND t.handle_time &lt; #{endTime}"
            + "<if test='scopeUserId != null'> AND (i.initiator_id = #{scopeUserId}"
            + "<if test='scopeDeptIds != null and scopeDeptIds.size() > 0'> OR i.dept_id IN "
            + "<foreach collection='scopeDeptIds' item='sd' open='(' separator=',' close=')'>#{sd}</foreach></if>"
            + ")</if></script>")
    long countDone(@Param("startTime") LocalDateTime startTime, @Param("endTime") LocalDateTime endTime,
                   @Param("scopeUserId") Long scopeUserId, @Param("scopeDeptIds") List<Long> scopeDeptIds);

    /** 概览-当前超时未处理：待处理且 due_time 已过。 */
    @Select("<script>SELECT COUNT(*) FROM flow_task t INNER JOIN flow_instance i ON i.id = t.instance_id "
            + "WHERE t.deleted = 0 AND t.task_status = 0 AND t.due_time IS NOT NULL "
            + "AND t.due_time &lt; CURRENT_TIMESTAMP"
            + "<if test='scopeUserId != null'> AND (i.initiator_id = #{scopeUserId}"
            + "<if test='scopeDeptIds != null and scopeDeptIds.size() > 0'> OR i.dept_id IN "
            + "<foreach collection='scopeDeptIds' item='sd' open='(' separator=',' close=')'>#{sd}</foreach></if>"
            + ")</if></script>")
    long countTimeoutPending(@Param("scopeUserId") Long scopeUserId, @Param("scopeDeptIds") List<Long> scopeDeptIds);

    /** 概览-近 N 天已结束实例的通过数 / 总数 / 已通过实例平均耗时（一次扫描聚合三个指标）。 */
    @Select("<script>SELECT SUM(CASE WHEN i.status = 2 THEN 1 ELSE 0 END) AS passedCount, "
            + "COUNT(*) AS closedCount, AVG(CASE WHEN i.status = 2 THEN i.duration_seconds END) AS avgSeconds "
            + "FROM flow_instance i WHERE i.deleted = 0 AND i.status IN (2, 3) "
            + "AND i.end_time &gt;= #{startTime} AND i.end_time &lt; #{endTime}"
            + "<if test='scopeUserId != null'> AND (i.initiator_id = #{scopeUserId}"
            + "<if test='scopeDeptIds != null and scopeDeptIds.size() > 0'> OR i.dept_id IN "
            + "<foreach collection='scopeDeptIds' item='sd' open='(' separator=',' close=')'>#{sd}</foreach></if>"
            + ")</if></script>")
    ReportClosedStatRow selectClosedStat(@Param("startTime") LocalDateTime startTime,
                                         @Param("endTime") LocalDateTime endTime,
                                         @Param("scopeUserId") Long scopeUserId,
                                         @Param("scopeDeptIds") List<Long> scopeDeptIds);

    /** 趋势-按日发起量：按 start_time 的日期分组。 */
    @Select("<script>SELECT CAST(i.start_time AS DATE) AS statDate, COUNT(*) AS countValue FROM flow_instance i "
            + "WHERE i.deleted = 0 AND i.start_time &gt;= #{startTime} AND i.start_time &lt; #{endTime}"
            + "<if test='scopeUserId != null'> AND (i.initiator_id = #{scopeUserId}"
            + "<if test='scopeDeptIds != null and scopeDeptIds.size() > 0'> OR i.dept_id IN "
            + "<foreach collection='scopeDeptIds' item='sd' open='(' separator=',' close=')'>#{sd}</foreach></if>"
            + ")</if>"
            + " GROUP BY CAST(i.start_time AS DATE)</script>")
    List<ReportTrendRow> trendStarts(@Param("startTime") LocalDateTime startTime,
                                     @Param("endTime") LocalDateTime endTime,
                                     @Param("scopeUserId") Long scopeUserId,
                                     @Param("scopeDeptIds") List<Long> scopeDeptIds);

    /** 趋势-按日完成量与平均耗时：完成口径为已结束（status ∈ 2/3/4/5），按 end_time 日期分组。 */
    @Select("<script>SELECT CAST(i.end_time AS DATE) AS statDate, COUNT(*) AS countValue, "
            + "AVG(i.duration_seconds) AS avgSeconds "
            + "FROM flow_instance i WHERE i.deleted = 0 AND i.status IN (2, 3, 4, 5) "
            + "AND i.end_time &gt;= #{startTime} AND i.end_time &lt; #{endTime}"
            + "<if test='scopeUserId != null'> AND (i.initiator_id = #{scopeUserId}"
            + "<if test='scopeDeptIds != null and scopeDeptIds.size() > 0'> OR i.dept_id IN "
            + "<foreach collection='scopeDeptIds' item='sd' open='(' separator=',' close=')'>#{sd}</foreach></if>"
            + ")</if>"
            + " GROUP BY CAST(i.end_time AS DATE)</script>")
    List<ReportTrendRow> trendFinishes(@Param("startTime") LocalDateTime startTime,
                                       @Param("endTime") LocalDateTime endTime,
                                       @Param("scopeUserId") Long scopeUserId,
                                       @Param("scopeDeptIds") List<Long> scopeDeptIds);

    /** 模板排行：按 flow_instance 的发起量倒序，最多 20 条（LIMIT 下推到数据库，不在应用层截断）。 */
    @Select("<script>SELECT i.flow_code AS flowCode, i.flow_name AS flowName, COUNT(*) AS startCount, "
            + "SUM(CASE WHEN i.status = 2 THEN 1 ELSE 0 END) AS passedCount, "
            + "AVG(CASE WHEN i.status = 2 THEN i.duration_seconds END) AS avgSeconds "
            + "FROM flow_instance i WHERE i.deleted = 0 "
            + "AND i.start_time &gt;= #{startTime} AND i.start_time &lt; #{endTime}"
            + "<if test='scopeUserId != null'> AND (i.initiator_id = #{scopeUserId}"
            + "<if test='scopeDeptIds != null and scopeDeptIds.size() > 0'> OR i.dept_id IN "
            + "<foreach collection='scopeDeptIds' item='sd' open='(' separator=',' close=')'>#{sd}</foreach></if>"
            + ")</if>"
            + " GROUP BY i.flow_code, i.flow_name ORDER BY COUNT(*) DESC, i.flow_code ASC LIMIT 20</script>")
    List<ReportByFlowVO> selectByFlow(@Param("startTime") LocalDateTime startTime,
                                      @Param("endTime") LocalDateTime endTime,
                                      @Param("scopeUserId") Long scopeUserId,
                                      @Param("scopeDeptIds") List<Long> scopeDeptIds);

    /**
     * 部门对比-发起量与平均耗时。
     * 部门名随本次聚合一次取回：LEFT JOIN sys_dept 取当前名称，回退到实例上的快照 dept_name，
     * 部门名变化不影响历史实例的可读性，也不产生逐部门查询。
     */
    @Select("<script>SELECT i.dept_id AS deptId, MAX(COALESCE(d.dept_name, i.dept_name)) AS deptName, "
            + "COUNT(*) AS startCount, AVG(CASE WHEN i.status = 2 THEN i.duration_seconds END) AS avgSeconds "
            + "FROM flow_instance i LEFT JOIN sys_dept d ON d.id = i.dept_id AND d.deleted = 0 "
            + "WHERE i.deleted = 0 AND i.dept_id IS NOT NULL "
            + "AND i.start_time &gt;= #{startTime} AND i.start_time &lt; #{endTime}"
            + "<if test='scopeUserId != null'> AND (i.initiator_id = #{scopeUserId}"
            + "<if test='scopeDeptIds != null and scopeDeptIds.size() > 0'> OR i.dept_id IN "
            + "<foreach collection='scopeDeptIds' item='sd' open='(' separator=',' close=')'>#{sd}</foreach></if>"
            + ")</if>"
            + " GROUP BY i.dept_id ORDER BY COUNT(*) DESC</script>")
    List<ReportByDeptVO> selectDeptStarts(@Param("startTime") LocalDateTime startTime,
                                          @Param("endTime") LocalDateTime endTime,
                                          @Param("scopeUserId") Long scopeUserId,
                                          @Param("scopeDeptIds") List<Long> scopeDeptIds);

    /** 部门对比-超时率：按部门统计区间内实例产生的任务数与超时任务数（一次聚合取回全部部门）。 */
    @Select("<script>SELECT i.dept_id AS deptId, COUNT(*) AS taskCount, "
            + "SUM(CASE WHEN t.due_time IS NOT NULL AND t.due_time &lt; COALESCE(t.handle_time, CURRENT_TIMESTAMP) "
            + "THEN 1 ELSE 0 END) AS timeoutCount "
            + "FROM flow_task t INNER JOIN flow_instance i ON i.id = t.instance_id "
            + "WHERE t.deleted = 0 AND i.deleted = 0 AND i.dept_id IS NOT NULL AND t.task_status &lt;&gt; 5 "
            + "AND i.start_time &gt;= #{startTime} AND i.start_time &lt; #{endTime}"
            + "<if test='scopeUserId != null'> AND (i.initiator_id = #{scopeUserId}"
            + "<if test='scopeDeptIds != null and scopeDeptIds.size() > 0'> OR i.dept_id IN "
            + "<foreach collection='scopeDeptIds' item='sd' open='(' separator=',' close=')'>#{sd}</foreach></if>"
            + ")</if>"
            + " GROUP BY i.dept_id</script>")
    List<ReportByDeptVO> selectDeptTimeouts(@Param("startTime") LocalDateTime startTime,
                                            @Param("endTime") LocalDateTime endTime,
                                            @Param("scopeUserId") Long scopeUserId,
                                            @Param("scopeDeptIds") List<Long> scopeDeptIds);

    /** 个人工作量：按处理人聚合区间内已处理任务的条数、平均处理时长与超时次数（按实例数据范围过滤）。 */
    @Select("<script>SELECT t.assignee_id AS userId, t.assignee_name AS userName, COUNT(*) AS doneCount, "
            + "AVG(TIMESTAMPDIFF(SECOND, t.create_time, t.handle_time)) AS avgHandleSecondsRaw, "
            + "SUM(CASE WHEN t.due_time IS NOT NULL AND t.handle_time &gt; t.due_time THEN 1 ELSE 0 END) AS timeoutCount "
            + "FROM flow_task t INNER JOIN flow_instance i ON i.id = t.instance_id "
            + "WHERE t.deleted = 0 AND t.task_status IN (1, 2, 3, 4) "
            + "AND t.handle_time &gt;= #{startTime} AND t.handle_time &lt; #{endTime}"
            + "<if test='scopeUserId != null'> AND (i.initiator_id = #{scopeUserId}"
            + "<if test='scopeDeptIds != null and scopeDeptIds.size() > 0'> OR i.dept_id IN "
            + "<foreach collection='scopeDeptIds' item='sd' open='(' separator=',' close=')'>#{sd}</foreach></if>"
            + ")</if>"
            + " GROUP BY t.assignee_id, t.assignee_name ORDER BY COUNT(*) DESC</script>")
    List<ReportByUserVO> selectByUser(@Param("startTime") LocalDateTime startTime,
                                      @Param("endTime") LocalDateTime endTime,
                                      @Param("scopeUserId") Long scopeUserId,
                                      @Param("scopeDeptIds") List<Long> scopeDeptIds);

    /** 节点卡点：按节点聚合平均停留秒数，按平均停留倒序前 10（LIMIT 下推，按实例数据范围过滤）。 */
    @Select("<script>SELECT t.node_code AS nodeCode, t.node_name AS nodeName, COUNT(*) AS handleCount, "
            + "AVG(TIMESTAMPDIFF(SECOND, t.create_time, t.handle_time)) AS avgSeconds "
            + "FROM flow_task t INNER JOIN flow_instance i ON i.id = t.instance_id "
            + "WHERE t.deleted = 0 AND t.task_status IN (1, 2, 3, 4) "
            + "AND t.handle_time &gt;= #{startTime} AND t.handle_time &lt; #{endTime}"
            + "<if test='scopeUserId != null'> AND (i.initiator_id = #{scopeUserId}"
            + "<if test='scopeDeptIds != null and scopeDeptIds.size() > 0'> OR i.dept_id IN "
            + "<foreach collection='scopeDeptIds' item='sd' open='(' separator=',' close=')'>#{sd}</foreach></if>"
            + ")</if>"
            + " GROUP BY t.node_code, t.node_name "
            + "ORDER BY AVG(TIMESTAMPDIFF(SECOND, t.create_time, t.handle_time)) DESC LIMIT 10</script>")
    List<ReportNodeCostVO> selectNodeCost(@Param("startTime") LocalDateTime startTime,
                                          @Param("endTime") LocalDateTime endTime,
                                          @Param("scopeUserId") Long scopeUserId,
                                          @Param("scopeDeptIds") List<Long> scopeDeptIds);
}
