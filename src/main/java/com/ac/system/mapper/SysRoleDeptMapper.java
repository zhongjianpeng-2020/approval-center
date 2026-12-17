package com.ac.system.mapper;

import com.ac.system.entity.SysRoleDept;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/**
 * 角色自定义数据范围部门关联 Mapper。
 * 唯一约束 uk_sys_role_dept(role_id, dept_id) 不含 deleted 列，逻辑删除后的行仍占位，
 * 重新分配部门时必须「复活」旧行而不是直接 INSERT，否则会撞唯一键
 * （与 SysRoleMenuMapper 的 menu 重分配写法完全一致）。
 */
@Mapper
public interface SysRoleDeptMapper extends BaseMapper<SysRoleDept> {

    @Select("SELECT * FROM sys_role_dept WHERE role_id = #{roleId} AND dept_id = #{deptId} LIMIT 1")
    SysRoleDept selectPairIncludeDeleted(@Param("roleId") Long roleId, @Param("deptId") Long deptId);

    @Update("UPDATE sys_role_dept SET deleted = 0, updated_time = CURRENT_TIMESTAMP, updated_by = #{operatorId} "
            + "WHERE role_id = #{roleId} AND dept_id = #{deptId}")
    int revivePair(@Param("roleId") Long roleId, @Param("deptId") Long deptId,
                   @Param("operatorId") Long operatorId);

    @Update("UPDATE sys_role_dept SET deleted = 1, updated_time = CURRENT_TIMESTAMP, updated_by = #{operatorId} "
            + "WHERE role_id = #{roleId} AND deleted = 0")
    int logicDeleteByRoleId(@Param("roleId") Long roleId, @Param("operatorId") Long operatorId);
}
