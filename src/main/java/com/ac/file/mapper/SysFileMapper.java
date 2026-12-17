package com.ac.file.mapper;

import com.ac.file.entity.SysFile;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

/**
 * 附件文件 Mapper：逻辑删除（deleted）由全局配置统一处理，selectById 自动过滤已删记录。
 */
@Mapper
public interface SysFileMapper extends BaseMapper<SysFile> {
}
