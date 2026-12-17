package com.ac.log.mapper;

import com.ac.log.entity.SysLogOper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;

/**
 * 操作日志 Mapper：查询用 BaseMapper + QueryWrapper；过期清理为物理删除（每天凌晨 180 天前）。
 */
@Mapper
public interface SysLogOperMapper extends BaseMapper<SysLogOper> {

    /** 物理删除 created_time 早于 cutoff 的操作日志（保留期清理）。 */
    @Delete("DELETE FROM sys_log_oper WHERE created_time < #{cutoff}")
    int deleteBefore(@Param("cutoff") LocalDateTime cutoff);
}
