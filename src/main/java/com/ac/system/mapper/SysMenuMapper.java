package com.ac.system.mapper;

import com.ac.system.entity.SysMenu;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

/**
 * SysMenu 表 Mapper（只做单表 CRUD 与少量聚合查询，不写业务分支）。
 */
@Mapper
public interface SysMenuMapper extends BaseMapper<SysMenu> {
}
