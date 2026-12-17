package com.ac.system.mapper;

import com.ac.system.entity.SysRole;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * SysRole 表 Mapper（只做单表 CRUD 与少量聚合查询，不写业务分支）。
 */
@Mapper
public interface SysRoleMapper extends BaseMapper<SysRole> {

    /**
     * 角色编码唯一性校验必须能看见「已逻辑删除」的行：sys_role 上的唯一键 uk_sys_role_code
     * 只约束 role_code，逻辑删除的行仍占位，复用同一个编码会在数据库层撞唯一键（50000）。
     * 因此用原生 @Select 绕开逻辑删除过滤，与 SysUserMapper.countByUsernameIncludeDeleted 同一口径。
     */
    @Select("SELECT COUNT(*) FROM sys_role WHERE role_code = #{roleCode}")
    int countByRoleCodeIncludeDeleted(@Param("roleCode") String roleCode);

    /** 查含已逻辑删除的角色编码占用行，用于把 40900 文案区分为「已存在」与「被已删除记录占用」。 */
    @Select("SELECT * FROM sys_role WHERE role_code = #{roleCode} LIMIT 1")
    SysRole selectByRoleCodeIncludeDeleted(@Param("roleCode") String roleCode);
}
