package com.ac.flow.callback.mapper;

import com.ac.flow.callback.entity.FlowCallbackLog;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.List;

/**
 * flow_callback_log Mapper：
 * - 扫描到期记录：status=0（待发）或 status=2 且 retry_count<3，next_retry_time 已到；
 * - 发送前用 claim 原子占位（顺带把 next_retry_time 置为租约到期时间），避免首次异步发送与扫描器重复发送；
 * - 结果回写：成功 status=1，失败 status=2 并按 1/5/30 分钟排下一次重试，三次重试后保持 status=2 死信。
 */
@Mapper
public interface FlowCallbackLogMapper extends BaseMapper<FlowCallbackLog> {

    /** 到期待发送/重试记录。 */
    @Select("SELECT * FROM flow_callback_log WHERE deleted = 0 AND next_retry_time IS NOT NULL "
            + "AND next_retry_time <= #{now} AND (status = 0 OR (status = 2 AND retry_count < 3)) "
            + "ORDER BY next_retry_time ASC, id ASC LIMIT #{limit}")
    List<FlowCallbackLog> selectDue(@Param("now") LocalDateTime now, @Param("limit") int limit);

    /**
     * 发送前占位：只有到期且仍可发送（status=0 或 status=2 且 retry_count<3）的记录才能被占走。
     * 占位后 next_retry_time 变成租约到期时间，在途期间扫描器不会重复捞起；进程崩溃时租约到期后会被重新扫描。
     */
    @Update("UPDATE flow_callback_log SET next_retry_time = #{leaseUntil}, updated_time = CURRENT_TIMESTAMP "
            + "WHERE id = #{id} AND deleted = 0 AND next_retry_time IS NOT NULL AND next_retry_time <= #{now} "
            + "AND (status = 0 OR (status = 2 AND retry_count < 3))")
    int claim(@Param("id") Long id, @Param("now") LocalDateTime now,
              @Param("leaseUntil") LocalDateTime leaseUntil);

    /** 发送成功：status=1，记录响应码与响应体（截断），清空错误与下次重试时间。 */
    @Update("UPDATE flow_callback_log SET status = 1, retry_count = #{retryCount}, "
            + "response_code = #{responseCode}, response_body = #{responseBody}, error = NULL, "
            + "next_retry_time = NULL, updated_time = CURRENT_TIMESTAMP WHERE id = #{id} AND deleted = 0")
    int markSuccess(@Param("id") Long id, @Param("retryCount") int retryCount,
                    @Param("responseCode") Integer responseCode, @Param("responseBody") String responseBody);

    /** 发送失败：status=2，记录响应码/响应体/错误，按参数更新重试次数与下次重试时间（死信时 nextRetryTime 传 null）。 */
    @Update("UPDATE flow_callback_log SET status = 2, retry_count = #{retryCount}, "
            + "next_retry_time = #{nextRetryTime}, response_code = #{responseCode}, "
            + "response_body = #{responseBody}, error = #{error}, updated_time = CURRENT_TIMESTAMP "
            + "WHERE id = #{id} AND deleted = 0")
    int markFailure(@Param("id") Long id, @Param("retryCount") int retryCount,
                    @Param("nextRetryTime") LocalDateTime nextRetryTime,
                    @Param("responseCode") Integer responseCode, @Param("responseBody") String responseBody,
                    @Param("error") String error);
}
