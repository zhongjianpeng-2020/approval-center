package com.ac.message.mapper;

import com.ac.message.entity.MsgNotice;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;

/**
 * msg_notice Mapper：未读数、未读同标题去重、置已读、全部已读。
 * 置已读 / 全部已读一律带 user_id 条件（只能改自己的消息）。
 */
@Mapper
public interface MsgNoticeMapper extends BaseMapper<MsgNotice> {

    /** 我的未读消息数。 */
    @Select("SELECT COUNT(*) FROM msg_notice WHERE user_id = #{userId} AND read_flag = 0 AND deleted = 0")
    long countUnread(@Param("userId") Long userId);

    /**
     * 去重口径：同一 (user, msg_type, instance_id) 且标题相同、仍未读的消息已存在就不再插入。
     * 已读后不再命中（用户已看过，可再次提醒）。
     */
    @Select("SELECT COUNT(*) FROM msg_notice WHERE user_id = #{userId} AND msg_type = #{msgType} "
            + "AND instance_id = #{instanceId} AND title = #{title} AND read_flag = 0 AND deleted = 0")
    int countUnreadSame(@Param("userId") Long userId, @Param("msgType") String msgType,
                        @Param("instanceId") Long instanceId, @Param("title") String title);

    /** 置已读：只允许改本人的未读消息（user_id 条件即越权防线）。 */
    @Update("UPDATE msg_notice SET read_flag = 1, read_time = #{readTime}, updated_time = CURRENT_TIMESTAMP, "
            + "version_no = version_no + 1 WHERE id = #{id} AND user_id = #{userId} AND read_flag = 0 AND deleted = 0")
    int markRead(@Param("id") Long id, @Param("userId") Long userId, @Param("readTime") LocalDateTime readTime);

    /** 全部已读：只改本人的未读消息，返回影响行数（即 updated）。 */
    @Update("UPDATE msg_notice SET read_flag = 1, read_time = #{readTime}, updated_time = CURRENT_TIMESTAMP, "
            + "version_no = version_no + 1 WHERE user_id = #{userId} AND read_flag = 0 AND deleted = 0")
    int markAllRead(@Param("userId") Long userId, @Param("readTime") LocalDateTime readTime);
}
