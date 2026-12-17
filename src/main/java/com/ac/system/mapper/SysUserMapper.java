package com.ac.system.mapper;

import com.ac.system.entity.SysUser;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * 用户表 Mapper。
 * 登录/唯一性校验必须能看见「已逻辑删除」的行：BaseMapper 会被逻辑删除插件追加 deleted=0，
 * 因此这里用原生 @Select 绕开逻辑删除过滤，才能区分 40101（不存在）与 40102（已停用/已删除）。
 */
@Mapper
public interface SysUserMapper extends BaseMapper<SysUser> {

    @Select("SELECT * FROM sys_user WHERE username = #{username} LIMIT 1")
    SysUser selectByUsernameIncludeDeleted(@Param("username") String username);

    @Select("SELECT COUNT(*) FROM sys_user WHERE username = #{username}")
    int countByUsernameIncludeDeleted(@Param("username") String username);
}
