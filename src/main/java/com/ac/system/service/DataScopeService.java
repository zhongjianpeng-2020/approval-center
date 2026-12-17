package com.ac.system.service;

import com.ac.common.security.CurrentUser;
import com.ac.common.security.UserContext;
import com.ac.common.web.BizException;
import com.ac.common.web.ResultCode;
import com.ac.system.entity.SysDept;
import com.ac.system.entity.SysRole;
import com.ac.system.entity.SysRoleDept;
import com.ac.system.entity.SysUserRole;
import com.ac.system.mapper.SysDeptMapper;
import com.ac.system.mapper.SysRoleDeptMapper;
import com.ac.system.mapper.SysRoleMapper;
import com.ac.system.mapper.SysUserRoleMapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 数据权限解析服务（需求 9.2）。
 *
 * <p>解析规则（按优先级）：</p>
 * <ol>
 *   <li>当前用户 perms 含 "*"（管理员）→ ALL；</li>
 *   <li>否则取用户所有启用角色（sys_user_role 未删除 + sys_role status=1）：任一角色 data_scope=1 → ALL；</li>
 *   <li>合并其余角色：data_scope=2 → 本人所在部门；data_scope=3 → 本人所在部门及全部子孙部门
 *       （按 sys_dept.parent_id 递归，visited 防环，不按 status 过滤，停用部门也按树结构计入）；
 *       data_scope=5 → 该角色 sys_role_dept 中未删除的部门；data_scope=4 → 仅本人；</li>
 *   <li>只要任一角色有部门范围（2/3/5）→ deptIds 并集 + 本人可见；没有任何部门范围才退化为仅本人。</li>
 * </ol>
 *
 * <p>注意：data_scope=2 是「本部门」（仅本人所在部门），data_scope=3 才是「本部门及以下」。</p>
 */
@Service
public class DataScopeService {

    private static final int SCOPE_ALL = 1;
    private static final int SCOPE_OWN_DEPT = 2;
    private static final int SCOPE_OWN_DEPT_AND_BELOW = 3;
    private static final int SCOPE_SELF = 4;
    private static final int SCOPE_CUSTOM = 5;

    private final SysUserRoleMapper sysUserRoleMapper;
    private final SysRoleMapper sysRoleMapper;
    private final SysRoleDeptMapper sysRoleDeptMapper;
    private final SysDeptMapper sysDeptMapper;

    public DataScopeService(SysUserRoleMapper sysUserRoleMapper, SysRoleMapper sysRoleMapper,
                            SysRoleDeptMapper sysRoleDeptMapper, SysDeptMapper sysDeptMapper) {
        this.sysUserRoleMapper = sysUserRoleMapper;
        this.sysRoleMapper = sysRoleMapper;
        this.sysRoleDeptMapper = sysRoleDeptMapper;
        this.sysDeptMapper = sysDeptMapper;
    }

    /** 解析当前登录用户（UserContext）的有效数据范围；未登录抛 40100。 */
    public DataScope current() {
        CurrentUser user = UserContext.get();
        if (user == null || user.getId() == null) {
            throw new BizException(ResultCode.UNAUTHORIZED);
        }
        return resolve(user);
    }

    /** 解析指定用户的有效数据范围（供内部复用与单测调用）。 */
    public DataScope resolve(CurrentUser user) {
        if (user == null || user.getId() == null) {
            return DataScope.onlySelf();
        }
        // 1) 管理员（perms 含 "*"）不受限
        if (user.getPerms() != null && user.getPerms().contains("*")) {
            return DataScope.all();
        }
        // 2) 启用角色
        List<SysUserRole> relations = sysUserRoleMapper.selectList(
                new QueryWrapper<SysUserRole>().eq("user_id", user.getId()).orderByAsc("role_id"));
        Set<Long> roleIds = new LinkedHashSet<Long>();
        for (SysUserRole relation : relations) {
            if (relation.getRoleId() != null) {
                roleIds.add(relation.getRoleId());
            }
        }
        if (roleIds.isEmpty()) {
            return DataScope.onlySelf();
        }
        List<SysRole> roles = sysRoleMapper.selectBatchIds(roleIds);
        if (roles == null || roles.isEmpty()) {
            return DataScope.onlySelf();
        }
        boolean hasDeptScope = false;
        boolean needOwnDept = false;
        boolean needOwnDeptAndBelow = false;
        List<Long> customRoleIds = new ArrayList<Long>();
        for (SysRole role : roles) {
            // 只取启用角色（status=1）；停用角色不参与数据范围合并
            if (role == null || role.getStatus() == null || role.getStatus().intValue() != 1) {
                continue;
            }
            int scope = role.getDataScope() == null ? SCOPE_SELF : role.getDataScope().intValue();
            if (scope == SCOPE_ALL) {
                return DataScope.all();
            }
            if (scope == SCOPE_OWN_DEPT) {
                hasDeptScope = true;
                needOwnDept = true;
            } else if (scope == SCOPE_OWN_DEPT_AND_BELOW) {
                hasDeptScope = true;
                needOwnDept = true;
                needOwnDeptAndBelow = true;
            } else if (scope == SCOPE_CUSTOM) {
                hasDeptScope = true;
                customRoleIds.add(role.getId());
            }
            // scope == 4：仅本人，不贡献部门范围
        }
        if (!hasDeptScope) {
            return DataScope.onlySelf();
        }
        Set<Long> deptIds = new LinkedHashSet<Long>();
        Long ownDeptId = user.getDeptId();
        if (needOwnDept && ownDeptId != null) {
            if (needOwnDeptAndBelow) {
                deptIds.addAll(ownDeptAndDescendants(ownDeptId));
            } else {
                deptIds.add(ownDeptId);
            }
        }
        if (!customRoleIds.isEmpty()) {
            List<SysRoleDept> deptRelations = sysRoleDeptMapper.selectList(
                    new QueryWrapper<SysRoleDept>().in("role_id", customRoleIds));
            for (SysRoleDept relation : deptRelations) {
                if (relation.getDeptId() != null) {
                    deptIds.add(relation.getDeptId());
                }
            }
        }
        return DataScope.ofDepts(deptIds);
    }

    /**
     * 本人所在部门 + 全部子孙部门（含停用部门；按 parent_id 建树后 DFS）。
     * visited 集合同时防止脏数据中的父子环导致死循环。
     */
    private Set<Long> ownDeptAndDescendants(Long ownDeptId) {
        Set<Long> result = new LinkedHashSet<Long>();
        result.add(ownDeptId);
        List<SysDept> depts = sysDeptMapper.selectList(null);
        if (depts == null || depts.isEmpty()) {
            return result;
        }
        Map<Long, List<Long>> children = new HashMap<Long, List<Long>>();
        for (SysDept dept : depts) {
            if (dept == null || dept.getId() == null || dept.getParentId() == null) {
                continue;
            }
            List<Long> list = children.get(dept.getParentId());
            if (list == null) {
                list = new ArrayList<Long>();
                children.put(dept.getParentId(), list);
            }
            list.add(dept.getId());
        }
        Set<Long> visited = new LinkedHashSet<Long>();
        List<Long> stack = new ArrayList<Long>();
        stack.add(ownDeptId);
        while (!stack.isEmpty()) {
            Long current = stack.remove(stack.size() - 1);
            if (current == null || !visited.add(current)) {
                continue;
            }
            result.add(current);
            List<Long> kids = children.get(current);
            if (kids != null) {
                for (Long kid : kids) {
                    if (kid != null && !visited.contains(kid)) {
                        stack.add(kid);
                    }
                }
            }
        }
        return result;
    }
}
