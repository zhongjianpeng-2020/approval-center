package com.ac.common.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;

/**
 * sys_config 只读实现：直接走 DataSource + 原生 JDBC，不新增 Mapper/依赖。
 * 查询口径：config_key 精确匹配、deleted=0、取 id 最大的一条；任何异常都降级为默认值。
 */
@Service
public class SysConfigServiceImpl implements SysConfigService {

    private static final Logger log = LoggerFactory.getLogger(SysConfigServiceImpl.class);

    private final DataSource dataSource;

    public SysConfigServiceImpl(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    @Override
    public String get(String key, String defaultValue) {
        if (key == null) {
            return defaultValue;
        }
        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement(
                     "SELECT config_value FROM sys_config WHERE config_key = ? AND deleted = 0 "
                             + "ORDER BY id DESC LIMIT 1")) {
            statement.setString(1, key);
            try (ResultSet resultSet = statement.executeQuery()) {
                if (resultSet.next()) {
                    String value = resultSet.getString(1);
                    if (value != null && !value.trim().isEmpty()) {
                        return value.trim();
                    }
                }
            }
        } catch (Exception e) {
            log.warn("[config] 读取 sys_config 失败 key={}：{}（使用代码默认值 {}）", key, e.getMessage(), defaultValue);
        }
        return defaultValue;
    }

    @Override
    public int getInt(String key, int defaultValue) {
        String value = get(key, null);
        if (value == null) {
            return defaultValue;
        }
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException e) {
            log.warn("[config] sys_config 值不是整数 key={} value={}，使用默认值 {}", key, value, defaultValue);
            return defaultValue;
        }
    }

    @Override
    public boolean getBoolean(String key, boolean defaultValue) {
        String value = get(key, null);
        if (value == null) {
            return defaultValue;
        }
        if ("true".equalsIgnoreCase(value) || "1".equals(value) || "yes".equalsIgnoreCase(value)) {
            return true;
        }
        if ("false".equalsIgnoreCase(value) || "0".equals(value) || "no".equalsIgnoreCase(value)) {
            return false;
        }
        return defaultValue;
    }
}
