package com.ac.flow.delegate.mapper;

import com.ac.flow.delegate.entity.FlowDelegate;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

/**
 * flow_delegate Mapper（单表 CRUD，生效判定条件用 QueryWrapper 表达）。
 */
@Mapper
public interface FlowDelegateMapper extends BaseMapper<FlowDelegate> {
}
