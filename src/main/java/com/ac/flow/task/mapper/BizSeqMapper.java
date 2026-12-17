package com.ac.flow.task.mapper;

import com.ac.flow.task.entity.BizSeq;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/**
 * biz_seq Mapper：号段式发号（P0-2）——一次 UPDATE 推进 step，号段在进程内分配（PLAN 5.4 第 2 步的号段化改造）。
 */
@Mapper
public interface BizSeqMapper extends BaseMapper<BizSeq> {

    /** 号段取值（P0-2）：一次把 seq_value 推进 step，行锁只持有这条 UPDATE 与随后的 SELECT 的时间。 */
    @Update("UPDATE biz_seq SET seq_value = seq_value + #{step}, updated_time = CURRENT_TIMESTAMP WHERE seq_key = #{seqKey}")
    int incrementBy(@Param("seqKey") String seqKey, @Param("step") int step);

    /** 首次建号：初始值直接置为一段（step），与号段分配器的起点计算保持一致。 */
    @Insert("INSERT INTO biz_seq (id, seq_key, seq_value, created_time, updated_time) "
            + "VALUES (#{id}, #{seqKey}, #{value}, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)")
    int insertSeqWithValue(@Param("id") Long id, @Param("seqKey") String seqKey, @Param("value") long value);

    @Select("SELECT seq_value FROM biz_seq WHERE seq_key = #{seqKey}")
    Long selectValue(@Param("seqKey") String seqKey);
}
