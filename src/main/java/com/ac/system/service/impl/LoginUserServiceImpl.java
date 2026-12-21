package com.ac.system.service.impl;

import com.ac.common.security.CurrentUser;
import com.ac.common.security.LoginUserService;
import com.ac.system.entity.SysDept;
import com.ac.system.entity.SysMenu;
import com.ac.system.entity.SysRole;
import com.ac.system.entity.SysRoleMenu;
import com.ac.system.entity.SysUser;
import com.ac.system.entity.SysUserRole;
import com.ac.system.mapper.SysDeptMapper;
import com.ac.system.mapper.SysMenuMapper;
import com.ac.system.mapper.SysRoleMapper;
import com.ac.system.mapper.SysRoleMenuMapper;
import com.ac.system.mapper.SysUserMapper;
import com.ac.system.mapper.SysUserRoleMapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 登录用户加载（common.security.LoginUserService 的 system 侧实现）。
 * 权限展开规则（PLAN 3.1 第 11 条）：
 * - role_code=ADMIN → perms = ["*"]；
 * - 其他角色 → sys_user_role → sys_role_menu → sys_menu.perm 去重。
 */
@Service
public class LoginUserServiceImpl implements LoginUserService {

    public static final String ADMIN_ROLE = "ADMIN";
    public static final String WILDCARD = "*";

    private final SysUserMapper sysUserMapper;
    private final SysDeptMapper sysDeptMapper;
    private final SysRoleMapper sysRoleMapper;
    private final SysUserRoleMapper sysUserRoleMapper;
    private final SysRoleMenuMapper sysRoleMenuMapper;
    private final SysMenuMapper sysMenuMapper;

    public LoginUserServiceImpl(SysUserMapper sysUserMapper, SysDeptMapper sysDeptMapper,
                                SysRoleMapper sysRoleMapper, SysUserRoleMapper sysUserRoleMapper,
                                SysRoleMenuMapper sysRoleMenuMapper, SysMenuMapper sysMenuMapper) {
        this.sysUserMapper = sysUserMapper;
        this.sysDeptMapper = sysDeptMapper;
        this.sysRoleMapper = sysRoleMapper;
        this.sysUserRoleMapper = sysUserRoleMapper;
        this.sysRoleMenuMapper = sysRoleMenuMapper;
        this.sysMenuMapper = sysMenuMapper;
    }

    @Override
    public CurrentUser loadByUserId(Long userId) {
        if (userId == null) {
            return null;
        }
        // selectById 带逻辑删除过滤：已删除用户直接返回 null（调用方转 40102）
        SysUser user = sysUserMapper.selectById(userId);
        if (user == null || user.getStatus() == null || user.getStatus().intValue() != 1) {
            return null;
        }
        CurrentUser currentUser = new CurrentUser();
        currentUser.setId(user.getId());
        currentUser.setUsername(user.getUsername());
        currentUser.setRealName(user.getRealName());
        currentUser.setDeptId(user.getDeptId());
        if (user.getDeptId() != null) {
            SysDept dept = sysDeptMapper.selectById(user.getDeptId());
            if (dept != null) {
                currentUser.setDeptName(dept.getDeptName());
            }
        }
        List<Long> roleIds = roleIdsOf(user.getId());
        List<String> roleCodes = new ArrayList<String>();
        if (!roleIds.isEmpty()) {
            List<SysRole> roles = sysRoleMapper.selectBatchIds(roleIds);
            for (SysRole role : roles) {
                if (role.getRoleCode() != null) {
                    roleCodes.add(role.getRoleCode());
                }
            }
        }
        currentUser.setRoles(roleCodes);
        currentUser.setPerms(roleCodes.contains(ADMIN_ROLE) ? wildcard() : permsOf(roleIds));
        return currentUser;
    }

    @Override
    public CurrentUser loadByUsername(String username) {
        if (username == null || username.trim().isEmpty()) {
            return null;
        }
        // BaseMapper 会自动追加 deleted = 0（逻辑删除过滤），这里再限定 status = 1：
        // 已删除 / 已停用 / 不存在的账号一律返回 null，与 loadByUserId 的语义保持一致。
        SysUser user = sysUserMapper.selectOne(new QueryWrapper<SysUser>()
                .eq("username", username.trim())
                .eq("status", 1)
                .last("LIMIT 1"));
        if (user == null) {
            return null;
        }
        return loadByUserId(user.getId());
    }

    private List<String> wildcard() {
        List<String> perms = new ArrayList<String>();
        perms.add(WILDCARD);
        return perms;
    }

    public List<Long> roleIdsOf(Long userId) {
        List<Long> roleIds = new ArrayList<Long>();
        List<SysUserRole> relations = sysUserRoleMapper.selectList(
                new QueryWrapper<SysUserRole>().eq("user_id", userId));
        for (SysUserRole relation : relations) {
            if (relation.getRoleId() != null && !roleIds.contains(relation.getRoleId())) {
                roleIds.add(relation.getRoleId());
            }
        }
        return roleIds;
    }

    public List<String> permsOf(List<Long> roleIds) {
        List<String> perms = new ArrayList<String>();
        if (roleIds == null || roleIds.isEmpty()) {
            return perms;
        }
        List<SysRoleMenu> relations = sysRoleMenuMapper.selectList(
                new QueryWrapper<SysRoleMenu>().in("role_id", roleIds));
        Set<Long> menuIds = new LinkedHashSet<Long>();
        for (SysRoleMenu relation : relations) {
            if (relation.getMenuId() != null) {
                menuIds.add(relation.getMenuId());
            }
        }
        if (menuIds.isEmpty()) {
            return perms;
        }
        List<SysMenu> menus = sysMenuMapper.selectBatchIds(menuIds);
        // 按菜单 id 升序展开权限标识，与 PLAN/验收文本中的顺序一致（apv:task:list → apv:instance:list → ...）
        menus.sort((SysMenu a, SysMenu b) -> {
            long ia = a.getId() == null ? 0L : a.getId().longValue();
            long ib = b.getId() == null ? 0L : b.getId().longValue();
            return Long.compare(ia, ib);
        });
        Set<String> distinct = new LinkedHashSet<String>();
        for (SysMenu menu : menus) {
            if (menu.getStatus() != null && menu.getStatus().intValue() == 1
                    && menu.getPerm() != null && !menu.getPerm().trim().isEmpty()) {
                distinct.add(menu.getPerm().trim());
            }
        }
        perms.addAll(distinct);
        return perms;
    }
}
