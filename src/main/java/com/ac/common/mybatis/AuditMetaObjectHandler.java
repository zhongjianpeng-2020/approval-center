package com.ac.common.mybatis;

import com.ac.common.security.UserContext;
import com.baomidou.mybatisplus.core.handlers.MetaObjectHandler;
import org.apache.ibatis.reflection.MetaObject;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;

/**
 * 审计字段自动填充：created_by/created_time/updated_by/updated_time。
 */
@Component
public class AuditMetaObjectHandler implements MetaObjectHandler {

    private static final String CREATED_BY = "createdBy";
    private static final String CREATED_TIME = "createdTime";
    private static final String UPDATED_BY = "updatedBy";
    private static final String UPDATED_TIME = "updatedTime";

    @Override
    public void insertFill(MetaObject metaObject) {
        LocalDateTime now = LocalDateTime.now();
        strictInsertFill(metaObject, CREATED_TIME, LocalDateTime.class, now);
        strictInsertFill(metaObject, UPDATED_TIME, LocalDateTime.class, now);
        Long userId = UserContext.getUserId();
        if (userId != null) {
            strictInsertFill(metaObject, CREATED_BY, Long.class, userId);
            strictInsertFill(metaObject, UPDATED_BY, Long.class, userId);
        }
    }

    @Override
    public void updateFill(MetaObject metaObject) {
        strictUpdateFill(metaObject, UPDATED_TIME, LocalDateTime.class, LocalDateTime.now());
        Long userId = UserContext.getUserId();
        if (userId != null) {
            strictUpdateFill(metaObject, UPDATED_BY, Long.class, userId);
        }
    }
}
