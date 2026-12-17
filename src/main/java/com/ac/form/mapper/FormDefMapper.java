package com.ac.form.mapper;

import com.ac.form.entity.FormDef;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * form_def 单表 Mapper。唯一键 uk_form_def_code 不含 deleted，编码查重必须能看见已逻辑删除的行。
 */
@Mapper
public interface FormDefMapper extends BaseMapper<FormDef> {

    @Select("SELECT * FROM form_def WHERE form_code = #{formCode} LIMIT 1")
    FormDef selectByCodeIncludeDeleted(@Param("formCode") String formCode);
}
