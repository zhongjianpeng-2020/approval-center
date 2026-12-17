package com.ac.system.mapper;

import com.ac.system.dto.DictTypeVO;
import com.ac.system.entity.SysDict;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Result;
import org.apache.ibatis.annotations.Results;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * SysDict 表 Mapper（只做单表 CRUD 与少量聚合查询，不写业务分支）。
 */
@Mapper
public interface SysDictMapper extends BaseMapper<SysDict> {

    /**
     * (dict_type, dict_code) 唯一性校验必须能看见已逻辑删除的行：uk_sys_dict 不含 deleted，
     * 逻辑删除的记录仍占位，直接 INSERT 会撞唯一键（50000）。原生 @Select 绕开逻辑删除过滤。
     */
    @Select("SELECT COUNT(*) FROM sys_dict WHERE dict_type = #{dictType} AND dict_code = #{dictCode}")
    int countByTypeAndCodeIncludeDeleted(@Param("dictType") String dictType, @Param("dictCode") String dictCode);

    /** 查含已逻辑删除的字典项占用行，用于 40900 文案区分「已存在」与「被已删除记录占用」。 */
    @Select("SELECT * FROM sys_dict WHERE dict_type = #{dictType} AND dict_code = #{dictCode} LIMIT 1")
    SysDict selectByTypeAndCodeIncludeDeleted(@Param("dictType") String dictType, @Param("dictCode") String dictCode);

    /** 字典类型汇总：按 dict_type 分组计数，只统计未逻辑删除的行。 */
    @Select("SELECT dict_type, COUNT(*) AS cnt FROM sys_dict WHERE deleted = 0 GROUP BY dict_type ORDER BY dict_type")
    @Results({
            @Result(column = "dict_type", property = "dictType"),
            @Result(column = "cnt", property = "count")
    })
    List<DictTypeVO> countGroupByType();
}
