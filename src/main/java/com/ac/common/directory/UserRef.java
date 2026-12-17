package com.ac.common.directory;

import java.io.Serializable;

/**
 * 审批人候选项（id + 姓名）。
 * common 定义、system 提供实现，避免 common 反向依赖业务包（与 LoginUserService 同一模式）。
 */
public class UserRef implements Serializable {

    private static final long serialVersionUID = 1L;

    private Long id;
    private String realName;

    public UserRef() {
    }

    public UserRef(Long id, String realName) {
        this.id = id;
        this.realName = realName;
    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getRealName() {
        return realName;
    }

    public void setRealName(String realName) {
        this.realName = realName;
    }
}
