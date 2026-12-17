package com.ac.open.mapper;

import com.ac.open.entity.OpenCallbackLog;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.List;

/**
 * open_callback_log Mapper：待发扫描、结果回写、手工重放复位。
 * 所有写操作都以 status = 0 为前置条件，避免与在途推送互相覆盖。
 */
@Mapper
public interface OpenCallbackLogMapper extends BaseMapper<OpenCallbackLog> {

    /** 同一实例同一事件只允许一条日志（重复触发回调时用它去重）。 */
    @Select("SELECT COUNT(*) FROM open_callback_log WHERE app_key = #{appKey} AND event_type = #{eventType} "
            + "AND instance_no = #{instanceNo} AND deleted = 0")
    int countByEvent(@Param("appKey") String appKey, @Param("eventType") String eventType,
                     @Param("instanceNo") String instanceNo);

    /** 到期待重试行：status=0、retry_count < 3、next_retry_time 已到。 */
    @Select("SELECT * FROM open_callback_log WHERE status = 0 AND deleted = 0 AND retry_count < 3 "
            + "AND next_retry_time IS NOT NULL AND next_retry_time <= #{now} "
            + "ORDER BY next_retry_time ASC, id ASC LIMIT #{limit}")
    List<OpenCallbackLog> selectDue(@Param("now") LocalDateTime now, @Param("limit") int limit);

    @Update("UPDATE open_callback_log SET status = #{status}, next_retry_time = #{nextRetryTime}, "
            + "retry_count = #{retryCount}, response_code = #{responseCode}, response_body = #{responseBody}, "
            + "updated_time = CURRENT_TIMESTAMP WHERE id = #{id} AND status = 0")
    int markResult(@Param("id") Long id, @Param("status") int status,
                   @Param("nextRetryTime") LocalDateTime nextRetryTime, @Param("retryCount") int retryCount,
                   @Param("responseCode") Integer responseCode, @Param("responseBody") String responseBody);

    /** 手工重放：复位为待发并清空上次结果；next_retry_time 置为 1 分钟后（首次推送立即触发）。 */
    @Update("UPDATE open_callback_log SET status = 0, retry_count = 0, next_retry_time = #{nextRetryTime}, "
            + "response_code = NULL, response_body = NULL, updated_time = CURRENT_TIMESTAMP WHERE id = #{id}")
    int resetForReplay(@Param("id") Long id, @Param("nextRetryTime") LocalDateTime nextRetryTime);
}
