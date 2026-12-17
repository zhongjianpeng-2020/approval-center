package com.ac.flow.model.mapper;

import com.ac.flow.model.entity.FlowModel;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * flow_model 单表 Mapper。
 */
@Mapper
public interface FlowModelMapper extends BaseMapper<FlowModel> {

    /** 唯一键 uk_flow_model_code 不含 deleted，编码查重要能看见逻辑删除行。 */
    @Select("SELECT COUNT(*) FROM flow_model WHERE flow_code = #{flowCode}")
    int countByCodeIncludeDeleted(@Param("flowCode") String flowCode);

    /** 已被某状态下流程引用的表单数量（表单改编码前的引用检查）。 */
    @Select("SELECT COUNT(*) FROM flow_model WHERE form_code = #{formCode} AND status = #{status} AND deleted = 0")
    int countByFormCodeAndStatus(@Param("formCode") String formCode, @Param("status") Integer status);
}
