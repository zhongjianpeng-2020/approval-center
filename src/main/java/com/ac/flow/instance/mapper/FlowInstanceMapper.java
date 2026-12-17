package com.ac.flow.instance.mapper;

import com.ac.flow.instance.dto.InstanceMineVO;
import com.ac.flow.instance.entity.FlowInstance;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.List;

/**
 * flow_instance Mapper。
 * 状态流转一律用「前置状态条件」更新（PLAN 5.6），影响行数 0 即视为状态已变（61002）。
 */
@Mapper
public interface FlowInstanceMapper extends BaseMapper<FlowInstance> {

    /** 推进当前节点（仅审批中）。 */
    @Update("UPDATE flow_instance SET current_node_code = #{nodeCode}, current_node_name = #{nodeName}, "
            + "version_no = version_no + 1, updated_time = CURRENT_TIMESTAMP "
            + "WHERE id = #{id} AND status = 1")
    int updateCurrentNode(@Param("id") Long id, @Param("nodeCode") String nodeCode,
                          @Param("nodeName") String nodeName);

    /** 到达 end：status=2、写结束时间与耗时、当前节点置为 end。 */
    @Update("UPDATE flow_instance SET status = 2, current_node_code = #{nodeCode}, current_node_name = #{nodeName}, "
            + "end_time = #{endTime}, duration_seconds = #{duration}, version_no = version_no + 1, "
            + "updated_time = CURRENT_TIMESTAMP WHERE id = #{id} AND status = 1")
    int complete(@Param("id") Long id, @Param("nodeCode") String nodeCode, @Param("nodeName") String nodeName,
                 @Param("endTime") LocalDateTime endTime, @Param("duration") Integer duration);

    /** 拒绝 / 撤回 / 终止：status 置为目标值并写结束时间。 */
    @Update("UPDATE flow_instance SET status = #{status}, end_time = #{endTime}, duration_seconds = #{duration}, "
            + "version_no = version_no + 1, updated_time = CURRENT_TIMESTAMP "
            + "WHERE id = #{id} AND status = 1")
    int close(@Param("id") Long id, @Param("status") Integer status,
              @Param("endTime") LocalDateTime endTime, @Param("duration") Integer duration);

    @Select("SELECT COUNT(*) FROM flow_instance WHERE instance_no = #{instanceNo}")
    int countByInstanceNo(@Param("instanceNo") String instanceNo);

    /** 60 秒内同发起人 + 同流程 + 同表单数据的重复提交查重（PLAN 5.6.3 轻量幂等）。 */
    @Select("SELECT * FROM flow_instance WHERE initiator_id = #{initiatorId} AND flow_code = #{flowCode} "
            + "AND form_data_json = #{formDataJson} AND created_time >= #{since} AND deleted = 0 "
            + "ORDER BY id DESC LIMIT 1")
    FlowInstance selectRecentDuplicate(@Param("initiatorId") Long initiatorId, @Param("flowCode") String flowCode,
                                       @Param("formDataJson") String formDataJson,
                                       @Param("since") LocalDateTime since);

    /**
     * 「我发起的」列表投影查询（P0-1）：
     * 1) 只取列表列，不加载 form_data_json / form_schema_json（每行 1.5~2 KB 的快照）；
     * 2) ORDER BY (start_time DESC, id DESC) 命中 idx_flow_instance_initiator_start，免排序；
     * 3) 分页用 limit/offset，COUNT 由 countMine 单独做一次（每请求只数一次，不重复全表计数）。
     */
    @Select("<script>"
            + "SELECT id AS id, instance_no AS instanceNo, title AS title, flow_name AS flowName, "
            + "status AS status, initiator_name AS initiatorName, dept_name AS deptName, "
            + "current_node_name AS currentNodeName, start_time AS startTime, end_time AS endTime, "
            + "duration_seconds AS durationSeconds, "
            // canWithdraw：与详情接口同口径——审批中 + 尚无 APPROVE/REJECT 记录（第一个审批节点未处理）
            // + 流程 allow_withdraw 非 0（流程缺失时按允许处理，与详情接口 model==null 的兜底一致）。
            // 列表本身按 initiator_id = 当前用户过滤，发起人条件天然满足。
            + "CASE WHEN status = 1 AND NOT EXISTS (SELECT 1 FROM flow_record r WHERE r.instance_id = flow_instance.id "
            + "AND r.deleted = 0 AND r.action IN ('APPROVE', 'REJECT')) "
            + "AND COALESCE((SELECT m.allow_withdraw FROM flow_model m WHERE m.flow_code = flow_instance.flow_code "
            + "AND m.deleted = 0 LIMIT 1), 1) != 0 THEN TRUE ELSE FALSE END AS canWithdraw "
            + "FROM flow_instance WHERE deleted = 0 AND initiator_id = #{initiatorId} "
            + "<if test='statuses != null and statuses.size() > 0'> AND status IN "
            + "<foreach collection='statuses' item='st' open='(' separator=',' close=')'>#{st}</foreach></if>"
            + "<if test='flowCode != null'> AND flow_code = #{flowCode}</if>"
            + "<if test='kw != null'> AND (title LIKE #{kw} OR instance_no LIKE #{kw})</if>"
            + " ORDER BY start_time DESC, id DESC LIMIT #{limit} OFFSET #{offset}"
            + "</script>")
    List<InstanceMineVO> pageMine(@Param("initiatorId") Long initiatorId, @Param("statuses") List<Integer> statuses,
                                  @Param("flowCode") String flowCode, @Param("kw") String kw,
                                  @Param("limit") long limit, @Param("offset") long offset);

    /** 与 pageMine 同条件的计数，每请求只执行一次。 */
    @Select("<script>"
            + "SELECT COUNT(*) FROM flow_instance WHERE deleted = 0 AND initiator_id = #{initiatorId} "
            + "<if test='statuses != null and statuses.size() > 0'> AND status IN "
            + "<foreach collection='statuses' item='st' open='(' separator=',' close=')'>#{st}</foreach></if>"
            + "<if test='flowCode != null'> AND flow_code = #{flowCode}</if>"
            + "<if test='kw != null'> AND (title LIKE #{kw} OR instance_no LIKE #{kw})</if>"
            + "</script>")
    Long countMine(@Param("initiatorId") Long initiatorId, @Param("statuses") List<Integer> statuses,
                   @Param("flowCode") String flowCode, @Param("kw") String kw);
}
