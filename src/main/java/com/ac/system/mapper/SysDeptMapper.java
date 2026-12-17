package com.ac.system.mapper;

import com.ac.system.entity.SysDept;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * SysDept 表 Mapper（只做单表 CRUD 与少量聚合查询，不写业务分支）。
 */
@Mapper
public interface SysDeptMapper extends BaseMapper<SysDept> {

    /**
     * 部门编码唯一性校验必须能看见「已逻辑删除」的行：sys_dept 上的唯一键 uk_sys_dept_code
     * 只约束 dept_code，逻辑删除的行仍占位，复用同一个编码会在数据库层撞唯一键（50000）。
     * 因此用原生 @Select 绕开逻辑删除过滤，与 SysUserMapper.countByUsernameIncludeDeleted 同一口径。
     */
    @Select("SELECT COUNT(*) FROM sys_dept WHERE dept_code = #{deptCode}")
    int countByDeptCodeIncludeDeleted(@Param("deptCode") String deptCode);
}
