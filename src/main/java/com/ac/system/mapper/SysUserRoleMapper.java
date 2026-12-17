package com.ac.system.mapper;

import com.ac.system.entity.SysUserRole;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/**
 * 用户角色关联 Mapper。
 * 唯一约束 uk_sys_user_role(user_id, role_id) 不含 deleted 列，逻辑删除后的行仍占位，
 * 因此重新分配角色时必须「复活」旧行而不是直接 INSERT，否则会撞唯一键。
 */
@Mapper
public interface SysUserRoleMapper extends BaseMapper<SysUserRole> {

    @Select("SELECT * FROM sys_user_role WHERE user_id = #{userId} AND role_id = #{roleId} LIMIT 1")
    SysUserRole selectPairIncludeDeleted(@Param("userId") Long userId, @Param("roleId") Long roleId);

    @Update("UPDATE sys_user_role SET deleted = 0, updated_time = CURRENT_TIMESTAMP, updated_by = #{operatorId} "
            + "WHERE user_id = #{userId} AND role_id = #{roleId}")
    int revivePair(@Param("userId") Long userId, @Param("roleId") Long roleId, @Param("operatorId") Long operatorId);

    @Update("UPDATE sys_user_role SET deleted = 1, updated_time = CURRENT_TIMESTAMP, updated_by = #{operatorId} "
            + "WHERE user_id = #{userId} AND deleted = 0")
    int logicDeleteByUserId(@Param("userId") Long userId, @Param("operatorId") Long operatorId);
}
