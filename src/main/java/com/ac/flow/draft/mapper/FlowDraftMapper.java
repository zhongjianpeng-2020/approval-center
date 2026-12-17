package com.ac.flow.draft.mapper;

import com.ac.flow.draft.entity.FlowDraft;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;

/**
 * flow_draft 单表 Mapper。
 */
@Mapper
public interface FlowDraftMapper extends BaseMapper<FlowDraft> {

    /**
     * 清理超期草稿（逻辑删除，保留行）：updated_time 早于 cutoff 且未删除。
     * 定时任务按 30 天保留期调用；影响行数即清理条数，供日志记录。
     */
    @Update("UPDATE flow_draft SET deleted = 1, updated_time = CURRENT_TIMESTAMP "
            + "WHERE deleted = 0 AND updated_time < #{cutoff}")
    int purgeExpired(@Param("cutoff") LocalDateTime cutoff);
}
