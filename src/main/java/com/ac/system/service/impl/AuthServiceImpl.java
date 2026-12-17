package com.ac.system.service.impl;

import com.ac.common.security.CurrentUser;
import com.ac.common.security.PasswordService;
import com.ac.common.security.TokenService;
import com.ac.common.security.UserContext;
import com.ac.common.web.BizException;
import com.ac.common.web.ResultCode;
import com.ac.log.service.LogService;
import com.ac.system.dto.ChangePasswordReq;
import com.ac.system.dto.LoginReq;
import com.ac.system.dto.LoginResp;
import com.ac.system.dto.UserInfoResp;
import com.ac.system.entity.SysUser;
import com.ac.system.mapper.SysUserMapper;
import com.ac.system.service.AuthService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;

/**
 * 登录鉴权实现：
 * - 口令错/账号不存在 → 40101；deleted=1 或 status=0 → 40102；
 * - 令牌为 HmacSHA256 自签，有效期 2 小时。
 */
@Service
public class AuthServiceImpl implements AuthService {

    private static final Logger log = LoggerFactory.getLogger(AuthServiceImpl.class);

    /** 需求 8.2：口令长度 8-32 位。 */
    private static final int PASSWORD_MIN_LENGTH = 8;
    private static final int PASSWORD_MAX_LENGTH = 32;
    /** 需求 8.2：大写字母 / 小写字母 / 数字 / 特殊字符 四类中至少三类。 */
    private static final int PASSWORD_MIN_CLASSES = 3;

    private final SysUserMapper sysUserMapper;
    private final PasswordService passwordService;
    private final TokenService tokenService;
    private final LogService logService;

    public AuthServiceImpl(SysUserMapper sysUserMapper, PasswordService passwordService, TokenService tokenService,
                           LogService logService) {
        this.sysUserMapper = sysUserMapper;
        this.passwordService = passwordService;
        this.tokenService = tokenService;
        this.logService = logService;
    }

    @Override
    public LoginResp login(LoginReq req) {
        if (req == null || isBlank(req.getUsername()) || isBlank(req.getPassword())) {
            // FR-SYS-05：参数缺失也记一条失败登录日志；message 只写原因，绝不写口令
            logService.recordLogin(req == null ? null : req.getUsername(), null, false, "账号与口令不能为空");
            throw new BizException(ResultCode.PARAM_INVALID, "参数校验失败：账号与口令不能为空");
        }
        String username = req.getUsername().trim();
        // 必须能看见已逻辑删除的账号，才能区分 40101 与 40102
        SysUser user = sysUserMapper.selectByUsernameIncludeDeleted(username);
        if (user == null) {
            log.warn("[login] 账号不存在 username={}", username);
            logService.recordLogin(username, null, false, "账号不存在");
            throw new BizException(ResultCode.LOGIN_FAILED);
        }
        if ((user.getDeleted() != null && user.getDeleted().intValue() == 1)
                || user.getStatus() == null || user.getStatus().intValue() != 1) {
            log.warn("[login] 账号已停用 username={} status={} deleted={}", username, user.getStatus(), user.getDeleted());
            logService.recordLogin(username, user.getId(), false, "账号已停用");
            throw new BizException(ResultCode.ACCOUNT_DISABLED);
        }
        if (!passwordService.matches(req.getPassword(), user.getSalt(), user.getPassword())) {
            log.warn("[login] 口令错误 username={}", username);
            logService.recordLogin(username, user.getId(), false, "口令错误");
            throw new BizException(ResultCode.LOGIN_FAILED);
        }
        String token = tokenService.issue(user.getId(), user.getUsername());
        // FR-SYS-05：成功登录写 sys_log_login（IP/UA 由 LogService 从当前请求提取，best-effort 不影响登录）
        logService.recordLogin(user.getUsername(), user.getId(), true, "登录成功");
        LoginResp resp = new LoginResp();
        resp.setToken(token);
        resp.setTokenType("Bearer");
        resp.setExpiresIn(tokenService.getExpireSeconds());
        resp.setUserId(user.getId());
        resp.setUsername(user.getUsername());
        resp.setRealName(user.getRealName());
        log.info("[login] 登录成功 userId={} username={}", user.getId(), user.getUsername());
        return resp;
    }

    @Override
    public UserInfoResp userinfo() {
        CurrentUser currentUser = UserContext.get();
        if (currentUser == null) {
            throw new BizException(ResultCode.UNAUTHORIZED);
        }
        UserInfoResp resp = new UserInfoResp();
        resp.setUserId(currentUser.getId());
        resp.setUsername(currentUser.getUsername());
        resp.setRealName(currentUser.getRealName());
        resp.setDeptId(currentUser.getDeptId());
        resp.setDeptName(currentUser.getDeptName());
        resp.setRoles(currentUser.getRoles());
        resp.setPerms(currentUser.getPerms());
        return resp;
    }

    @Override
    public void logout() {
        // 无状态令牌：服务端只清理线程上下文，令牌由前端丢弃后自然失效
        UserContext.clear();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void changePassword(ChangePasswordReq req) {
        CurrentUser currentUser = UserContext.get();
        if (currentUser == null || currentUser.getId() == null) {
            throw new BizException(ResultCode.UNAUTHORIZED);
        }
        String oldPassword = req == null ? null : req.getOldPassword();
        String newPassword = req == null ? null : req.getNewPassword();
        SysUser user = sysUserMapper.selectById(currentUser.getId());
        if (user == null) {
            throw new BizException(ResultCode.UNAUTHORIZED);
        }
        // 1) 原口令必须与当前用户口令摘要匹配（复用 PasswordService 的 PBKDF2 校验）
        if (oldPassword == null || !passwordService.matches(oldPassword, user.getSalt(), user.getPassword())) {
            log.warn("[auth] 修改口令失败：原密码不正确 userId={}", user.getId());
            throw new BizException(ResultCode.PARAM_INVALID, "原密码不正确");
        }
        // 2) 新口令强度：长度 8-32 位，且大写字母/小写字母/数字/特殊字符 四类中至少三类
        validateNewPassword(newPassword);
        // 3) 新口令不能与原口令相同（同时比对明文与摘要，避免等价口令绕过）
        if (newPassword.equals(oldPassword)
                || passwordService.matches(newPassword, user.getSalt(), user.getPassword())) {
            throw new BizException(ResultCode.PARAM_INVALID, "新口令不能与原口令相同");
        }
        // 4) 新的随机盐重新计算摘要写回 sys_user（salt + password）
        String salt = passwordService.randomSalt();
        SysUser update = new SysUser();
        update.setId(user.getId());
        update.setSalt(salt);
        update.setPassword(passwordService.encode(newPassword, salt));
        sysUserMapper.updateById(update);
        log.info("[auth] 修改口令成功 userId={} username={}", user.getId(), user.getUsername());
    }

    /**
     * 新口令强度校验（需求 8.2）：长度 8-32；大写字母、小写字母、数字、特殊字符四类至少含三类。
     * 不满足时返回 40001 并说明是长度问题还是缺少哪类字符；空白字符不计入任何一类。
     */
    private void validateNewPassword(String newPassword) {
        if (newPassword == null) {
            throw new BizException(ResultCode.PARAM_INVALID, "新口令长度必须为 8-32 位");
        }
        int length = newPassword.length();
        if (length < PASSWORD_MIN_LENGTH || length > PASSWORD_MAX_LENGTH) {
            throw new BizException(ResultCode.PARAM_INVALID,
                    "新口令长度必须为 8-32 位，当前长度为 " + length);
        }
        boolean upper = false;
        boolean lower = false;
        boolean digit = false;
        boolean special = false;
        for (int i = 0; i < length; i++) {
            char c = newPassword.charAt(i);
            if (c >= 'A' && c <= 'Z') {
                upper = true;
            } else if (c >= 'a' && c <= 'z') {
                lower = true;
            } else if (c >= '0' && c <= '9') {
                digit = true;
            } else if (!Character.isWhitespace(c)) {
                special = true;
            }
        }
        int classes = (upper ? 1 : 0) + (lower ? 1 : 0) + (digit ? 1 : 0) + (special ? 1 : 0);
        if (classes < PASSWORD_MIN_CLASSES) {
            List<String> missing = new ArrayList<String>();
            if (!upper) {
                missing.add("大写字母");
            }
            if (!lower) {
                missing.add("小写字母");
            }
            if (!digit) {
                missing.add("数字");
            }
            if (!special) {
                missing.add("特殊字符");
            }
            throw new BizException(ResultCode.PARAM_INVALID,
                    "新口令强度不足：长度 8-32 位且须包含大写字母、小写字母、数字、特殊字符四类中的至少三类，当前缺少："
                            + String.join("、", missing));
        }
    }

    private boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }
}
