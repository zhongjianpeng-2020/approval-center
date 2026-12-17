package com.ac.open.mapper;

import com.ac.open.entity.OpenApp;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * open_app Mapper。自定义 SQL 一律显式带 deleted = 0（逻辑删除只对 BaseMapper 自动生效）。
 */
@Mapper
public interface OpenAppMapper extends BaseMapper<OpenApp> {

    @Select("SELECT * FROM open_app WHERE app_key = #{appKey} AND deleted = 0 LIMIT 1")
    OpenApp selectByAppKey(@Param("appKey") String appKey);
}
