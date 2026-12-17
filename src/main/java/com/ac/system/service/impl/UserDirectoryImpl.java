package com.ac.system.service.impl;

import com.ac.common.directory.UserDirectory;
import com.ac.common.directory.UserRef;
import com.ac.system.entity.SysDept;
import com.ac.system.entity.SysRole;
import com.ac.system.entity.SysUser;
import com.ac.system.entity.SysUserRole;
import com.ac.system.mapper.SysDeptMapper;
import com.ac.system.mapper.SysRoleMapper;
import com.ac.system.mapper.SysUserMapper;
import com.ac.system.mapper.SysUserRoleMapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 组织/人员只读目录实现（system 提供、common 定义接口），供流程引擎解析审批人。
 */
@Service
public class UserDirectoryImpl implements UserDirectory {

    private final SysUserMapper sysUserMapper;
    private final SysDeptMapper sysDeptMapper;
    private final SysRoleMapper sysRoleMapper;
    private final SysUserRoleMapper sysUserRoleMapper;

    public UserDirectoryImpl(SysUserMapper sysUserMapper, SysDeptMapper sysDeptMapper,
                             SysRoleMapper sysRoleMapper, SysUserRoleMapper sysUserRoleMapper) {
        this.sysUserMapper = sysUserMapper;
        this.sysDeptMapper = sysDeptMapper;
        this.sysRoleMapper = sysRoleMapper;
        this.sysUserRoleMapper = sysUserRoleMapper;
    }

    @Override
    public List<UserRef> findEnabledUsersByIds(Collection<Long> ids) {
        Map<Long, UserRef> result = new LinkedHashMap<Long, UserRef>();
        if (ids == null || ids.isEmpty()) {
            return new ArrayList<UserRef>(result.values());
        }
        for (Long id : ids) {
            if (id == null) {
                continue;
            }
            SysUser user = sysUserMapper.selectById(id);
            if (user == null || user.getStatus() == null || user.getStatus() != 1) {
                continue;
            }
            result.put(user.getId(), new UserRef(user.getId(), user.getRealName()));
        }
        return new ArrayList<UserRef>(result.values());
    }

    @Override
    public List<UserRef> findEnabledUsersByRoleCodes(Collection<String> roleCodes) {
        Map<Long, UserRef> result = new LinkedHashMap<Long, UserRef>();
        if (roleCodes == null || roleCodes.isEmpty()) {
            return new ArrayList<UserRef>(result.values());
        }
        QueryWrapper<SysRole> roleWrapper = new QueryWrapper<SysRole>();
        roleWrapper.in("role_code", roleCodes);
        List<SysRole> roles = sysRoleMapper.selectList(roleWrapper);
        if (roles.isEmpty()) {
            return new ArrayList<UserRef>(result.values());
        }
        List<Long> roleIds = new ArrayList<Long>();
        for (SysRole role : roles) {
            roleIds.add(role.getId());
        }
        QueryWrapper<SysUserRole> pairWrapper = new QueryWrapper<SysUserRole>();
        pairWrapper.in("role_id", roleIds);
        List<SysUserRole> pairs = sysUserRoleMapper.selectList(pairWrapper);
        List<Long> userIds = new ArrayList<Long>();
        for (SysUserRole pair : pairs) {
            userIds.add(pair.getUserId());
        }
        for (UserRef ref : findEnabledUsersByIds(userIds)) {
            result.put(ref.getId(), ref);
        }
        return new ArrayList<UserRef>(result.values());
    }

    @Override
    public UserRef findDeptLeader(Long deptId, int maxLevels) {
        Long current = deptId;
        int level = 0;
        while (current != null && current.longValue() > 0L && level < maxLevels) {
            level++;
            SysDept dept = sysDeptMapper.selectById(current);
            if (dept == null) {
                return null;
            }
            if (dept.getLeaderId() != null) {
                SysUser leader = sysUserMapper.selectById(dept.getLeaderId());
                if (leader != null && leader.getStatus() != null && leader.getStatus() == 1) {
                    return new UserRef(leader.getId(), leader.getRealName());
                }
            }
            current = dept.getParentId();
        }
        return null;
    }

    /**
     * BR-08：自审剔除后审批人为空时上溯一级。
     * 1) 先沿 sys_user.leader_id 取「发起人直属上级的上级」；
     * 2) 退化为「上级部门负责人」（跳过发起人所在部门本身）；
     * 两者都没有则返回 null，由 ApproverResolver 落 admin 兜底。
     */
    @Override
    public UserRef findEscalatedApprover(Long initiatorId, Long deptId, int maxLevels) {
        SysUser initiator = initiatorId == null ? null : sysUserMapper.selectById(initiatorId);
        Long leaderId = initiator == null ? null : initiator.getLeaderId();
        int guard = 0;
        while (leaderId != null && guard++ < maxLevels) {
            SysUser leader = sysUserMapper.selectById(leaderId);
            if (leader == null) {
                break;
            }
            Long upperId = leader.getLeaderId();
            if (upperId != null && (initiatorId == null || !upperId.equals(initiatorId))) {
                SysUser upper = sysUserMapper.selectById(upperId);
                if (isEnabled(upper)) {
                    return new UserRef(upper.getId(), upper.getRealName());
                }
            }
            leaderId = upperId;
        }
        SysDept dept = deptId == null ? null : sysDeptMapper.selectById(deptId);
        if (dept != null && dept.getParentId() != null) {
            UserRef up = findDeptLeader(dept.getParentId(), maxLevels);
            if (up != null && (initiatorId == null || !initiatorId.equals(up.getId()))) {
                return up;
            }
        }
        return null;
    }

    private boolean isEnabled(SysUser user) {
        return user != null && user.getStatus() != null && user.getStatus() == 1;
    }

    @Override
    public Integer userStatus(Long id) {
        if (id == null) {
            return null;
        }
        SysUser user = sysUserMapper.selectById(id);
        return user == null ? null : user.getStatus();
    }

    @Override
    public boolean existsUser(Long id) {
        if (id == null) {
            return false;
        }
        SysUser user = sysUserMapper.selectById(id);
        return user != null && user.getStatus() != null && user.getStatus() == 1;
    }

    @Override
    public boolean existsRole(String roleCode) {
        if (roleCode == null || roleCode.trim().isEmpty()) {
            return false;
        }
        QueryWrapper<SysRole> wrapper = new QueryWrapper<SysRole>();
        wrapper.eq("role_code", roleCode.trim());
        return sysRoleMapper.selectCount(wrapper) > 0;
    }

    /**
     * LEADER_LEVEL：沿 sys_user.leader_id 向上走 level 步。
     * 1) 中途链路断开（leader_id 为空或用户被删）→ null，由 ApproverResolver 走 BR-08；
     * 2) 终点用户已停用 → null（停用的人不能成为审批人）；
     * 3) 最多走 5 步（由 ApproverResolver 的 1..5 校验保证），防脏数据成环。
     */
    @Override
    public UserRef findLeaderLevel(Long initiatorId, int level) {
        if (initiatorId == null || level <= 0) {
            return null;
        }
        SysUser current = sysUserMapper.selectById(initiatorId);
        for (int step = 0; step < level; step++) {
            if (current == null || current.getLeaderId() == null) {
                return null;
            }
            current = sysUserMapper.selectById(current.getLeaderId());
        }
        if (!isEnabled(current)) {
            return null;
        }
        return new UserRef(current.getId(), current.getRealName());
    }

    /** DEPT_MEMBER：只取本部门（dept_id IN (...)），不含子部门，剔除由 ApproverResolver 统一处理。 */
    @Override
    public List<UserRef> findEnabledUsersByDeptIds(Collection<Long> deptIds) {
        Map<Long, UserRef> result = new LinkedHashMap<Long, UserRef>();
        if (deptIds == null || deptIds.isEmpty()) {
            return new ArrayList<UserRef>(result.values());
        }
        QueryWrapper<SysUser> wrapper = new QueryWrapper<SysUser>();
        wrapper.in("dept_id", deptIds);
        wrapper.eq("status", 1);
        wrapper.orderByAsc("id");
        List<SysUser> users = sysUserMapper.selectList(wrapper);
        for (SysUser user : users) {
            result.put(user.getId(), new UserRef(user.getId(), user.getRealName()));
        }
        return new ArrayList<UserRef>(result.values());
    }

    /** FORM_FIELD：V1 人员控件存的是姓名文本（可逗号分隔多人），按姓名精确匹配启用用户。 */
    @Override
    public List<UserRef> findEnabledUsersByRealNames(Collection<String> realNames) {
        Map<Long, UserRef> result = new LinkedHashMap<Long, UserRef>();
        if (realNames == null || realNames.isEmpty()) {
            return new ArrayList<UserRef>(result.values());
        }
        List<String> names = new ArrayList<String>();
        for (String name : realNames) {
            if (name != null && !name.trim().isEmpty()) {
                names.add(name.trim());
            }
        }
        if (names.isEmpty()) {
            return new ArrayList<UserRef>(result.values());
        }
        QueryWrapper<SysUser> wrapper = new QueryWrapper<SysUser>();
        wrapper.in("real_name", names);
        wrapper.eq("status", 1);
        wrapper.orderByAsc("id");
        List<SysUser> users = sysUserMapper.selectList(wrapper);
        for (SysUser user : users) {
            result.put(user.getId(), new UserRef(user.getId(), user.getRealName()));
        }
        return new ArrayList<UserRef>(result.values());
    }

    /** SELF_SELECT：values 为空时的候选范围 = 全部启用用户。 */
    @Override
    public List<UserRef> findAllEnabledUsers() {
        QueryWrapper<SysUser> wrapper = new QueryWrapper<SysUser>();
        wrapper.eq("status", 1);
        wrapper.orderByAsc("id");
        List<SysUser> users = sysUserMapper.selectList(wrapper);
        Map<Long, UserRef> result = new LinkedHashMap<Long, UserRef>();
        for (SysUser user : users) {
            result.put(user.getId(), new UserRef(user.getId(), user.getRealName()));
        }
        return new ArrayList<UserRef>(result.values());
    }

    /** 部门存在（未逻辑删除）。 */
    @Override
    public boolean existsDept(Long deptId) {
        if (deptId == null) {
            return false;
        }
        return sysDeptMapper.selectById(deptId) != null;
    }
}
