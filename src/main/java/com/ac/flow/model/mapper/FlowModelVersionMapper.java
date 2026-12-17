package com.ac.flow.model.mapper;

import com.ac.flow.model.entity.FlowModelVersion;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

/**
 * flow_model_version 单表 Mapper（只增不删，无修改/删除快照的接口）。
 */
@Mapper
public interface FlowModelVersionMapper extends BaseMapper<FlowModelVersion> {
}
