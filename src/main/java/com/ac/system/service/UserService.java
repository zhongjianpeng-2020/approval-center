package com.ac.system.service;

import com.ac.common.web.PageResult;
import com.ac.system.dto.UserOptionVO;
import com.ac.system.dto.UserQuery;
import com.ac.system.dto.UserSaveReq;
import com.ac.system.dto.UserVO;

import java.util.List;

/**
 * 用户管理服务（PLAN 3.3 第 5-10 号）。
 */
public interface UserService {

    PageResult<UserVO> page(UserQuery query);

    /**
     * 人员选择（转办 / 加签弹窗用）：登录即可读，不校验 system:user:list。
     * 只返回 status=1 且未被逻辑删除的用户；keyword 模糊匹配 username / realName / userNo；
     * limit 默认 50、上限 100。
     */
    List<UserOptionVO> options(String keyword, Integer limit);

    UserVO detail(Long id);

    Long create(UserSaveReq req);

    void update(Long id, UserSaveReq req);

    /**
     * 逻辑删除（status=0 且 deleted=1），删除后该账号登录返回 40102。
     */
    void delete(Long id);

    void resetPassword(Long id, String newPassword);
}
