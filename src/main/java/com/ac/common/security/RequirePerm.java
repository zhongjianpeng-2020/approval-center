package com.ac.common.security;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 接口级权限标识（PLAN 3.1 第 10 条）：缺少权限标识返回 40300，admin 的 "*" 通配直接放行。
 * 可标在方法或类上，方法优先；多个值之间为「任一命中即放行」。
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.METHOD, ElementType.TYPE})
public @interface RequirePerm {

    String[] value();
}
