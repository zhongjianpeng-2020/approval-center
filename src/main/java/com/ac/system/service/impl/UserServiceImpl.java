package com.ac.system.service.impl;

import com.ac.common.security.PasswordService;
import com.ac.common.security.UserContext;
import com.ac.common.util.PageUtils;
import com.ac.common.web.BizException;
import com.ac.common.web.PageResult;
import com.ac.common.web.ResultCode;
import com.ac.system.dto.UserOptionVO;
import com.ac.system.dto.UserQuery;
import com.ac.system.dto.UserSaveReq;
import com.ac.system.dto.UserVO;
import com.ac.system.entity.SysDept;
import com.ac.system.entity.SysRole;
import com.ac.system.entity.SysUser;
import com.ac.system.entity.SysUserRole;
import com.ac.system.mapper.SysDeptMapper;
import com.ac.system.mapper.SysRoleMapper;
import com.ac.system.mapper.SysUserMapper;
import com.ac.system.mapper.SysUserRoleMapper;
import com.ac.system.service.DataScope;
import com.ac.system.service.DataScopeService;
import com.ac.system.service.UserService;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 用户管理实现（PLAN 3.3 第 5-10 号）。
 * 列表项补齐 deptName / leaderName / roleIds / roleNames；
 * 删除为逻辑删除（status=0 且 deleted=1），删除后登录返回 40102。
 */
@Service
public class UserServiceImpl implements UserService {

    private static final Logger log = LoggerFactory.getLogger(UserServiceImpl.class);

    /** 人员选择接口的缺省条数与硬上限（GET /api/v1/users/options）。 */
    private static final int DEFAULT_OPTION_LIMIT = 50;
    private static final int MAX_OPTION_LIMIT = 100;

    private final SysUserMapper sysUserMapper;
    private final SysDeptMapper sysDeptMapper;
    private final SysRoleMapper sysRoleMapper;
    private final SysUserRoleMapper sysUserRoleMapper;
    private final PasswordService passwordService;
    private final DataScopeService dataScopeService;

    public UserServiceImpl(SysUserMapper sysUserMapper, SysDeptMapper sysDeptMapper, SysRoleMapper sysRoleMapper,
                           SysUserRoleMapper sysUserRoleMapper, PasswordService passwordService,
                           DataScopeService dataScopeService) {
        this.sysUserMapper = sysUserMapper;
        this.sysDeptMapper = sysDeptMapper;
        this.sysRoleMapper = sysRoleMapper;
        this.sysUserRoleMapper = sysUserRoleMapper;
        this.passwordService = passwordService;
        this.dataScopeService = dataScopeService;
    }

    @Override
    public PageResult<UserVO> page(UserQuery query) {
        UserQuery condition = query == null ? new UserQuery() : query;
        Page<SysUser> page = PageUtils.page(condition.getPageNum(), condition.getPageSize());
        QueryWrapper<SysUser> wrapper = new QueryWrapper<SysUser>();
        String keyword = condition.getKeyword();
        if (keyword != null && !keyword.trim().isEmpty()) {
            String like = keyword.trim();
            wrapper.and(w -> w.like("username", like).or().like("real_name", like).or().like("user_no", like));
        }
        if (condition.getDeptId() != null) {
            wrapper.eq("dept_id", condition.getDeptId());
        }
        if (condition.getStatus() != null) {
            wrapper.eq("status", condition.getStatus());
        }
        // 需求 9.2：数据权限作用于列表查询——非 ALL 时只返回 deptIds 范围内或本人的用户；
        // 仅本人（没有任何部门范围）时只返回自己。原有 keyword/deptId/status 筛选照旧叠加。
        DataScope scope = dataScopeService.current();
        if (!scope.isAll()) {
            final Long currentUserId = UserContext.getUserId();
            if (scope.selfOnly() || scope.deptIds().isEmpty()) {
                wrapper.eq("id", currentUserId);
            } else {
                final Set<Long> scopeDeptIds = new LinkedHashSet<Long>(scope.deptIds());
                wrapper.and(w -> w.in("dept_id", scopeDeptIds).or().eq("id", currentUserId));
            }
        }
        wrapper.orderByAsc("id");
        Page<SysUser> result = sysUserMapper.selectPage(page, wrapper);
        List<UserVO> list = new ArrayList<UserVO>();
        for (SysUser user : result.getRecords()) {
            list.add(toVO(user, true));
        }
        return new PageResult<UserVO>(list, result.getTotal(), result.getCurrent(), result.getSize());
    }

    /**
     * 人员选择（登录即可读）：status=1 且未逻辑删除；keyword 模糊匹配账号/姓名/工号。
     * deptName 统一批量解析（一次 selectBatchIds），不做逐行查询的 N+1。
     */
    @Override
    public List<UserOptionVO> options(String keyword, Integer limit) {
        int size = limit == null || limit.intValue() <= 0 ? DEFAULT_OPTION_LIMIT : limit.intValue();
        if (size > MAX_OPTION_LIMIT) {
            size = MAX_OPTION_LIMIT;
        }
        QueryWrapper<SysUser> wrapper = new QueryWrapper<SysUser>();
        wrapper.eq("status", Integer.valueOf(1));
        if (!isBlank(keyword)) {
            String like = keyword.trim();
            wrapper.and(w -> w.like("username", like).or().like("real_name", like).or().like("user_no", like));
        }
        wrapper.orderByAsc("id");
        // size 为内部归一化后的 int（50/100 或用户给定 <=100），不存在拼接注入面
        wrapper.last("LIMIT " + size);
        List<SysUser> users = sysUserMapper.selectList(wrapper);
        List<Long> deptIds = new ArrayList<Long>();
        for (SysUser user : users) {
            if (user.getDeptId() != null && !deptIds.contains(user.getDeptId())) {
                deptIds.add(user.getDeptId());
            }
        }
        Map<Long, String> deptNames = new LinkedHashMap<Long, String>();
        if (!deptIds.isEmpty()) {
            List<SysDept> depts = sysDeptMapper.selectBatchIds(deptIds);
            for (SysDept dept : depts) {
                deptNames.put(dept.getId(), dept.getDeptName());
            }
        }
        List<UserOptionVO> list = new ArrayList<UserOptionVO>();
        for (SysUser user : users) {
            UserOptionVO vo = new UserOptionVO();
            vo.setId(user.getId());
            vo.setRealName(user.getRealName());
            vo.setUsername(user.getUsername());
            vo.setDeptName(user.getDeptId() == null ? null : deptNames.get(user.getDeptId()));
            list.add(vo);
        }
        return list;
    }

    @Override
    public UserVO detail(Long id) {
        SysUser user = id == null ? null : sysUserMapper.selectById(id);
        if (user == null) {
            throw new BizException(ResultCode.NOT_FOUND, "用户不存在");
        }
        // 需求 9.2：详情访问超出数据范围返回 40300（管理员不受限；本人始终可见）
        DataScope scope = dataScopeService.current();
        if (!scope.canSee(user.getDeptId(), user.getId(), UserContext.getUserId())) {
            throw new BizException(ResultCode.FORBIDDEN, "无权查看该用户：超出数据权限范围");
        }
        return toVO(user, true);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Long create(UserSaveReq req) {
        if (req == null || isBlank(req.getUsername())) {
            throw new BizException(ResultCode.PARAM_INVALID, "参数校验失败：账号不能为空");
        }
        if (isBlank(req.getPassword())) {
            throw new BizException(ResultCode.PARAM_INVALID, "参数校验失败：口令不能为空");
        }
        if (isBlank(req.getRealName())) {
            throw new BizException(ResultCode.PARAM_INVALID, "参数校验失败：姓名不能为空");
        }
        String username = req.getUsername().trim();
        if (sysUserMapper.countByUsernameIncludeDeleted(username) > 0) {
            throw new BizException(ResultCode.CONFLICT, "账号已存在：" + username);
        }
        String salt = passwordService.randomSalt();
        SysUser user = new SysUser();
        user.setUsername(username);
        user.setSalt(salt);
        user.setPassword(passwordService.encode(req.getPassword(), salt));
        user.setRealName(req.getRealName().trim());
        user.setUserNo(req.getUserNo());
        user.setDeptId(req.getDeptId());
        user.setPhone(req.getPhone());
        user.setEmail(req.getEmail());
        user.setLeaderId(req.getLeaderId());
        user.setStatus(req.getStatus() == null ? Integer.valueOf(1) : req.getStatus());
        user.setRemark(req.getRemark());
        sysUserMapper.insert(user);
        assignRoles(user.getId(), req.getRoleIds());
        log.info("[user] 新增用户 id={} username={}", user.getId(), user.getUsername());
        return user.getId();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void update(Long id, UserSaveReq req) {
        SysUser exist = id == null ? null : sysUserMapper.selectById(id);
        if (exist == null) {
            throw new BizException(ResultCode.NOT_FOUND, "用户不存在");
        }
        if (req == null) {
            throw new BizException(ResultCode.PARAM_INVALID, "参数校验失败：请求体不能为空");
        }
        if (req.getRealName() != null && req.getRealName().trim().isEmpty()) {
            throw new BizException(ResultCode.PARAM_INVALID, "参数校验失败：姓名不能为空");
        }
        // username 不可改、password 不经此接口（PLAN 3.3 第 8 号）
        SysUser update = new SysUser();
        update.setId(id);
        update.setRealName(req.getRealName());
        update.setUserNo(req.getUserNo());
        update.setDeptId(req.getDeptId());
        update.setPhone(req.getPhone());
        update.setEmail(req.getEmail());
        update.setLeaderId(req.getLeaderId());
        update.setStatus(req.getStatus());
        update.setRemark(req.getRemark());
        sysUserMapper.updateById(update);
        assignRoles(id, req.getRoleIds());
        log.info("[user] 修改用户 id={}", id);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void delete(Long id) {
        SysUser exist = id == null ? null : sysUserMapper.selectById(id);
        if (exist == null) {
            throw new BizException(ResultCode.NOT_FOUND, "用户不存在");
        }
        // 逻辑停用：status=0（PLAN 3.3 第 9 号）+ 逻辑删除 deleted=1
        SysUser update = new SysUser();
        update.setId(id);
        update.setStatus(Integer.valueOf(0));
        sysUserMapper.updateById(update);
        sysUserMapper.deleteById(id);
        log.info("[user] 逻辑删除用户 id={} username={}", id, exist.getUsername());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void resetPassword(Long id, String newPassword) {
        if (isBlank(newPassword)) {
            throw new BizException(ResultCode.PARAM_INVALID, "参数校验失败：新口令不能为空");
        }
        SysUser exist = id == null ? null : sysUserMapper.selectById(id);
        if (exist == null) {
            throw new BizException(ResultCode.NOT_FOUND, "用户不存在");
        }
        String salt = passwordService.randomSalt();
        SysUser update = new SysUser();
        update.setId(id);
        update.setSalt(salt);
        update.setPassword(passwordService.encode(newPassword, salt));
        sysUserMapper.updateById(update);
        log.info("[user] 重置口令 id={}", id);
    }

    /**
     * 角色分配：唯一约束 (user_id, role_id) 不含 deleted，逻辑删除的行仍占位，
     * 因此「先全部逻辑删除 → 逐条复活或新增」，避免撞唯一键。
     */
    private void assignRoles(Long userId, List<Long> roleIds) {
        if (roleIds == null) {
            return;
        }
        Long operatorId = UserContext.getUserId();
        sysUserRoleMapper.logicDeleteByUserId(userId, operatorId);
        Set<Long> distinct = new LinkedHashSet<Long>();
        for (Long roleId : roleIds) {
            if (roleId != null) {
                distinct.add(roleId);
            }
        }
        for (Long roleId : distinct) {
            SysUserRole exist = sysUserRoleMapper.selectPairIncludeDeleted(userId, roleId);
            if (exist != null) {
                sysUserRoleMapper.revivePair(userId, roleId, operatorId);
            } else {
                SysUserRole relation = new SysUserRole();
                relation.setUserId(userId);
                relation.setRoleId(roleId);
                sysUserRoleMapper.insert(relation);
            }
        }
    }

    private UserVO toVO(SysUser user, boolean withRelations) {
        UserVO vo = new UserVO();
        vo.setId(user.getId());
        vo.setUsername(user.getUsername());
        vo.setRealName(user.getRealName());
        vo.setUserNo(user.getUserNo());
        vo.setDeptId(user.getDeptId());
        vo.setPhone(user.getPhone());
        vo.setEmail(user.getEmail());
        vo.setLeaderId(user.getLeaderId());
        vo.setStatus(user.getStatus());
        vo.setCreatedTime(user.getCreatedTime());
        if (withRelations) {
            if (user.getDeptId() != null) {
                SysDept dept = sysDeptMapper.selectById(user.getDeptId());
                if (dept != null) {
                    vo.setDeptName(dept.getDeptName());
                }
            }
            if (user.getLeaderId() != null) {
                SysUser leader = sysUserMapper.selectById(user.getLeaderId());
                if (leader != null) {
                    vo.setLeaderName(leader.getRealName());
                }
            }
            List<SysUserRole> relations = sysUserRoleMapper.selectList(
                    new QueryWrapper<SysUserRole>().eq("user_id", user.getId()));
            List<Long> roleIds = new ArrayList<Long>();
            for (SysUserRole relation : relations) {
                if (relation.getRoleId() != null) {
                    roleIds.add(relation.getRoleId());
                }
            }
            vo.setRoleIds(roleIds);
            List<String> roleNames = new ArrayList<String>();
            if (!roleIds.isEmpty()) {
                List<SysRole> roles = sysRoleMapper.selectBatchIds(roleIds);
                for (SysRole role : roles) {
                    roleNames.add(role.getRoleName());
                }
            }
            vo.setRoleNames(roleNames);
        }
        return vo;
    }

    private boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }
}
