package com.ac.flow.cc.mapper;

import com.ac.flow.cc.dto.CcItemVO;
import com.ac.flow.cc.entity.FlowCc;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.List;

/**
 * flow_cc Mapper：写入（引擎推送）、我的抄送分页、未读数、置已读、参与人判定。
 * 置已读一律带 user_id 条件（只能改自己的），影响 0 行由 Service 判为已读/无权限。
 */
@Mapper
public interface FlowCcMapper extends BaseMapper<FlowCc> {

    /** 同一实例 + 同一抄送节点 + 同一人 是否已推送过（退回后重走该节点不重复推送）。 */
    @Select("SELECT COUNT(*) FROM flow_cc WHERE instance_id = #{instanceId} AND node_code = #{nodeCode} "
            + "AND user_id = #{userId} AND deleted = 0")
    int countByInstanceNodeUser(@Param("instanceId") Long instanceId, @Param("nodeCode") String nodeCode,
                                @Param("userId") Long userId);

    /** 实例的全部抄送记录（详情页 ccUsers 用）。 */
    @Select("SELECT * FROM flow_cc WHERE instance_id = #{instanceId} AND deleted = 0 "
            + "ORDER BY created_time ASC, id ASC")
    List<FlowCc> selectByInstance(@Param("instanceId") Long instanceId);

    /** 参与人判定：该实例是否抄送给了此人。 */
    @Select("SELECT COUNT(*) FROM flow_cc WHERE instance_id = #{instanceId} AND user_id = #{userId} AND deleted = 0")
    int countByInstanceAndUser(@Param("instanceId") Long instanceId, @Param("userId") Long userId);

    /** 我的未读抄送数。 */
    @Select("SELECT COUNT(*) FROM flow_cc WHERE user_id = #{userId} AND read_flag = 0 AND deleted = 0")
    long countUnread(@Param("userId") Long userId);

    /**
     * 我的抄送分页：flow_cc 按 (user_id, read_flag) 索引过滤，再回表 flow_instance 取展示字段；
     * keyword 只匹配标题与单号（与「我发起的」「待办」口径一致）。
     */
    @Select("<script>"
            + "SELECT c.id AS id, c.instance_id AS instanceId, i.instance_no AS instanceNo, i.title AS title, "
            + "i.flow_name AS flowName, c.node_name AS nodeName, i.initiator_name AS initiatorName, "
            + "c.read_flag AS readFlag, c.created_time AS createTime "
            + "FROM flow_cc c INNER JOIN flow_instance i ON i.id = c.instance_id "
            + "WHERE c.deleted = 0 AND i.deleted = 0 AND c.user_id = #{userId} "
            + "<if test='kw != null'> AND (i.title LIKE #{kw} OR i.instance_no LIKE #{kw})</if>"
            + " ORDER BY c.created_time DESC, c.id DESC LIMIT #{limit} OFFSET #{offset}"
            + "</script>")
    List<CcItemVO> pageMy(@Param("userId") Long userId, @Param("kw") String kw,
                          @Param("limit") long limit, @Param("offset") long offset);

    /** 与 pageMy 同条件的计数。 */
    @Select("<script>"
            + "SELECT COUNT(*) FROM flow_cc c INNER JOIN flow_instance i ON i.id = c.instance_id "
            + "WHERE c.deleted = 0 AND i.deleted = 0 AND c.user_id = #{userId} "
            + "<if test='kw != null'> AND (i.title LIKE #{kw} OR i.instance_no LIKE #{kw})</if>"
            + "</script>")
    Long countMy(@Param("userId") Long userId, @Param("kw") String kw);

    /** 置已读：只允许改本人的未读记录（user_id 条件即越权防线）。 */
    @Update("UPDATE flow_cc SET read_flag = 1, read_time = #{readTime}, version_no = version_no + 1, "
            + "updated_time = CURRENT_TIMESTAMP, updated_by = #{userId} "
            + "WHERE id = #{id} AND user_id = #{userId} AND read_flag = 0 AND deleted = 0")
    int markRead(@Param("id") Long id, @Param("userId") Long userId, @Param("readTime") LocalDateTime readTime);
}
