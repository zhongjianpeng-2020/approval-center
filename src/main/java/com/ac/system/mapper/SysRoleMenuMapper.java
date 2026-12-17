package com.ac.system.mapper;

import com.ac.system.entity.SysRoleMenu;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/**
 * 角色菜单关联 Mapper。
 * 唯一约束 uk_sys_role_menu(role_id, menu_id) 不含 deleted 列，逻辑删除后的行仍占位，
 * 因此重新分配菜单权限时必须「复活」旧行而不是直接 INSERT，否则会撞唯一键
 * （与 SysUserRoleMapper 的 user_role 重分配写法完全一致）。
 */
@Mapper
public interface SysRoleMenuMapper extends BaseMapper<SysRoleMenu> {

    @Select("SELECT * FROM sys_role_menu WHERE role_id = #{roleId} AND menu_id = #{menuId} LIMIT 1")
    SysRoleMenu selectPairIncludeDeleted(@Param("roleId") Long roleId, @Param("menuId") Long menuId);

    @Update("UPDATE sys_role_menu SET deleted = 0, updated_time = CURRENT_TIMESTAMP, updated_by = #{operatorId} "
            + "WHERE role_id = #{roleId} AND menu_id = #{menuId}")
    int revivePair(@Param("roleId") Long roleId, @Param("menuId") Long menuId,
                   @Param("operatorId") Long operatorId);

    @Update("UPDATE sys_role_menu SET deleted = 1, updated_time = CURRENT_TIMESTAMP, updated_by = #{operatorId} "
            + "WHERE role_id = #{roleId} AND deleted = 0")
    int logicDeleteByRoleId(@Param("roleId") Long roleId, @Param("operatorId") Long operatorId);

    @Update("UPDATE sys_role_menu SET deleted = 1, updated_time = CURRENT_TIMESTAMP, updated_by = #{operatorId} "
            + "WHERE menu_id = #{menuId} AND deleted = 0")
    int logicDeleteByMenuId(@Param("menuId") Long menuId, @Param("operatorId") Long operatorId);
}
