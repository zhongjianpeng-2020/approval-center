package com.ac.system.service.impl;

import com.ac.common.security.UserContext;
import com.ac.common.web.BizException;
import com.ac.common.web.ResultCode;
import com.ac.system.dto.RoleDetailVO;
import com.ac.system.dto.RoleMenuReq;
import com.ac.system.dto.RoleOptionVO;
import com.ac.system.dto.RoleSaveReq;
import com.ac.system.dto.RoleVO;
import com.ac.system.entity.SysDept;
import com.ac.system.entity.SysMenu;
import com.ac.system.entity.SysRole;
import com.ac.system.entity.SysRoleDept;
import com.ac.system.entity.SysRoleMenu;
import com.ac.system.entity.SysUserRole;
import com.ac.system.mapper.SysDeptMapper;
import com.ac.system.mapper.SysMenuMapper;
import com.ac.system.mapper.SysRoleDeptMapper;
import com.ac.system.mapper.SysRoleMapper;
import com.ac.system.mapper.SysRoleMenuMapper;
import com.ac.system.mapper.SysUserRoleMapper;
import com.ac.system.service.RoleService;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 角色管理实现（PLAN 3.3 第 12 号 + 角色维护增删改查）：
 * 1) list / detail：列表与详情（详情含 menuIds）；
 * 2) options：登录即可读的角色选择（行为不变）；
 * 3) create / update / delete / assignMenus：角色维护，写操作全部走 MyBatis-Plus 逻辑删除。
 *
 * <p>唯一键口径：uk_sys_role_code(role_code) 与 uk_sys_role_menu(role_id, menu_id) 都不含 deleted，
 * 逻辑删除后的行仍占位。因此角色编码唯一性用原生 SQL 连已删行一起查；
 * 菜单重分配按「先逻辑删旧关联 → 逐条复活或新增」处理，与 UserServiceImpl.assignRoles 同一写法。</p>
 */
@Service
public class RoleServiceImpl implements RoleService {

    private static final Logger log = LoggerFactory.getLogger(RoleServiceImpl.class);

    /** 内置角色：禁止删除；其中 ADMIN / FLOW_ADMIN / EMPLOYEE 的角色编码也不允许改（ADMIN 编码决定 "*" 通配）。 */
    private static final Set<String> BUILTIN_ROLE_CODES = Collections.unmodifiableSet(
            new LinkedHashSet<String>(Arrays.asList("ADMIN", "FLOW_ADMIN", "EMPLOYEE")));

    /** 与 db schema 的列长度一致，超长在业务层返回 40001，不让数据库抛 50000。 */
    private static final int MAX_CODE_LENGTH = 50;
    private static final int MAX_NAME_LENGTH = 50;
    private static final int MAX_REMARK_LENGTH = 255;

    private final SysRoleMapper sysRoleMapper;
    private final SysRoleMenuMapper sysRoleMenuMapper;
    private final SysRoleDeptMapper sysRoleDeptMapper;
    private final SysMenuMapper sysMenuMapper;
    private final SysDeptMapper sysDeptMapper;
    private final SysUserRoleMapper sysUserRoleMapper;

    public RoleServiceImpl(SysRoleMapper sysRoleMapper, SysRoleMenuMapper sysRoleMenuMapper,
                           SysRoleDeptMapper sysRoleDeptMapper, SysMenuMapper sysMenuMapper,
                           SysDeptMapper sysDeptMapper, SysUserRoleMapper sysUserRoleMapper) {
        this.sysRoleMapper = sysRoleMapper;
        this.sysRoleMenuMapper = sysRoleMenuMapper;
        this.sysRoleDeptMapper = sysRoleDeptMapper;
        this.sysMenuMapper = sysMenuMapper;
        this.sysDeptMapper = sysDeptMapper;
        this.sysUserRoleMapper = sysUserRoleMapper;
    }

    @Override
    public List<RoleVO> list(Integer status) {
        QueryWrapper<SysRole> wrapper = new QueryWrapper<SysRole>();
        if (status != null) {
            wrapper.eq("status", status);
        }
        wrapper.orderByAsc("sort_no").orderByAsc("id");
        List<SysRole> roles = sysRoleMapper.selectList(wrapper);
        List<RoleVO> list = new ArrayList<RoleVO>();
        for (SysRole role : roles) {
            RoleVO vo = new RoleVO();
            fill(vo, role);
            list.add(vo);
        }
        return list;
    }

    /**
     * 角色详情：在列表字段基础上返回 menuIds（该角色已分配且未删除的 sys_menu id，按 id 升序）。
     */
    @Override
    public RoleDetailVO detail(Long id) {
        SysRole role = id == null ? null : sysRoleMapper.selectById(id);
        if (role == null) {
            throw new BizException(ResultCode.NOT_FOUND, "角色不存在");
        }
        RoleDetailVO vo = new RoleDetailVO();
        fill(vo, role);
        List<SysRoleMenu> relations = sysRoleMenuMapper.selectList(new QueryWrapper<SysRoleMenu>()
                .eq("role_id", id).orderByAsc("menu_id"));
        Set<Long> menuIds = new LinkedHashSet<Long>();
        for (SysRoleMenu relation : relations) {
            if (relation.getMenuId() != null) {
                menuIds.add(relation.getMenuId());
            }
        }
        vo.setMenuIds(new ArrayList<Long>(menuIds));
        // 需求 9.2：dataScope=5 自定义部门范围回显（未删除的 sys_role_dept，按 dept_id 升序）
        List<Long> deptIds = new ArrayList<Long>();
        if (role.getDataScope() != null && role.getDataScope().intValue() == 5) {
            List<SysRoleDept> deptRelations = sysRoleDeptMapper.selectList(new QueryWrapper<SysRoleDept>()
                    .eq("role_id", id).orderByAsc("dept_id"));
            for (SysRoleDept relation : deptRelations) {
                if (relation.getDeptId() != null) {
                    deptIds.add(relation.getDeptId());
                }
            }
        }
        vo.setDeptIds(deptIds);
        return vo;
    }

    /**
     * 角色选择（登录即可读）：status=1；@TableLogic 自动排除 deleted=1；按 id 升序。
     * 只暴露 id / roleCode / roleName，不返回 dataScope / status 等管理字段。
     */
    @Override
    public List<RoleOptionVO> options() {
        QueryWrapper<SysRole> wrapper = new QueryWrapper<SysRole>();
        wrapper.eq("status", Integer.valueOf(1));
        wrapper.orderByAsc("id");
        List<SysRole> roles = sysRoleMapper.selectList(wrapper);
        List<RoleOptionVO> list = new ArrayList<RoleOptionVO>(roles.size());
        for (SysRole role : roles) {
            RoleOptionVO vo = new RoleOptionVO();
            vo.setId(role.getId());
            vo.setRoleCode(role.getRoleCode());
            vo.setRoleName(role.getRoleName());
            list.add(vo);
        }
        return list;
    }

    /**
     * 新增角色（POST /api/v1/roles）：
     * roleCode / roleName 必填；roleCode 唯一（含已逻辑删除行，重复 40900）；
     * dataScope 只能 1..5（缺省 4）；status 只能 0/1（缺省 1）；sortNo 缺省 0；
     * 传了 menuIds 则同时写入 sys_role_menu（每个 menuId 必须指向未删除菜单）。
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public Long create(RoleSaveReq req) {
        if (req == null) {
            throw new BizException(ResultCode.PARAM_INVALID, "参数校验失败：请求体不能为空");
        }
        String roleCode = requireText(req.getRoleCode(), "角色编码", MAX_CODE_LENGTH);
        String roleName = requireText(req.getRoleName(), "角色名称", MAX_NAME_LENGTH);
        Integer dataScope = req.getDataScope() == null ? Integer.valueOf(4) : req.getDataScope();
        checkDataScope(dataScope);
        Integer status = req.getStatus() == null ? Integer.valueOf(1) : req.getStatus();
        checkStatus(status);
        String remark = normalizeRemark(req.getRemark());
        if (sysRoleMapper.countByRoleCodeIncludeDeleted(roleCode) > 0) {
            throw conflictRoleCode(roleCode);
        }

        SysRole role = new SysRole();
        role.setRoleCode(roleCode);
        role.setRoleName(roleName);
        role.setDataScope(dataScope);
        role.setSortNo(req.getSortNo() == null ? Integer.valueOf(0) : req.getSortNo());
        role.setStatus(status);
        role.setRemark(remark);
        sysRoleMapper.insert(role);
        if (req.getMenuIds() != null) {
            assignMenus(role.getId(), req.getMenuIds());
        }
        // 需求 9.2：仅 dataScope=5 时保存自定义部门范围；其它范围忽略 deptIds
        if (dataScope.intValue() == 5 && req.getDeptIds() != null) {
            assignDepts(role.getId(), req.getDeptIds());
        }
        log.info("[role] 新增角色 id={} code={} name={} menuIds={} deptIds={}", role.getId(), roleCode, roleName,
                req.getMenuIds() == null ? "-" : String.valueOf(req.getMenuIds().size()),
                dataScope.intValue() == 5 && req.getDeptIds() != null
                        ? String.valueOf(req.getDeptIds().size()) : "-");
        return role.getId();
    }

    /**
     * 修改角色（PUT /api/v1/roles/{id}）：字段不传（null）= 不改；remark 传 "" 表示清空；
     * menuIds 为 null 表示不动菜单权限，传 [] 表示清空全部菜单权限。
     * roleCode 允许不改；若修改则须保持唯一（含已删行）；内置角色的 roleCode 不允许修改。
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void update(Long id, RoleSaveReq req) {
        SysRole exist = id == null ? null : sysRoleMapper.selectById(id);
        if (exist == null) {
            throw new BizException(ResultCode.NOT_FOUND, "角色不存在");
        }
        if (req == null) {
            throw new BizException(ResultCode.PARAM_INVALID, "参数校验失败：请求体不能为空");
        }
        String roleCode = exist.getRoleCode();
        if (req.getRoleCode() != null) {
            roleCode = requireText(req.getRoleCode(), "角色编码", MAX_CODE_LENGTH);
            if (!roleCode.equals(exist.getRoleCode())) {
                if (isBuiltin(exist.getRoleCode())) {
                    throw new BizException(ResultCode.CONFLICT,
                            "内置角色不允许修改角色编码：" + exist.getRoleCode());
                }
                if (sysRoleMapper.countByRoleCodeIncludeDeleted(roleCode) > 0) {
                    throw conflictRoleCode(roleCode);
                }
            }
        }
        String roleName = req.getRoleName() == null
                ? exist.getRoleName() : requireText(req.getRoleName(), "角色名称", MAX_NAME_LENGTH);
        Integer dataScope = req.getDataScope() == null ? exist.getDataScope() : req.getDataScope();
        checkDataScope(dataScope);
        Integer status = req.getStatus() == null ? exist.getStatus() : req.getStatus();
        checkStatus(status);
        Integer sortNo = req.getSortNo() == null ? exist.getSortNo() : req.getSortNo();

        SysRole update = new SysRole();
        update.setId(id);
        update.setRoleCode(roleCode);
        update.setRoleName(roleName);
        update.setDataScope(dataScope);
        update.setStatus(status);
        update.setSortNo(sortNo);
        UpdateWrapper<SysRole> clearWrapper = new UpdateWrapper<SysRole>();
        clearWrapper.eq("id", id);
        boolean needClear = false;
        if (req.getRemark() != null) {
            String remark = normalizeRemark(req.getRemark());
            if (remark == null) {
                // 显式置空走 UpdateWrapper：MyBatis-Plus 默认忽略实体里的 null 字段
                clearWrapper.set("remark", null);
                needClear = true;
            } else {
                update.setRemark(remark);
            }
        }
        if (needClear) {
            sysRoleMapper.update(update, clearWrapper);
        } else {
            sysRoleMapper.updateById(update);
        }
        if (req.getMenuIds() != null) {
            assignMenus(id, req.getMenuIds());
        }
        // 需求 9.2：dataScope=5 时按传参同步 sys_role_dept（null=不改，[]=清空）；
        // dataScope!=5 时忽略 deptIds 并清空该角色已存的 sys_role_dept
        if (dataScope.intValue() == 5) {
            if (req.getDeptIds() != null) {
                assignDepts(id, req.getDeptIds());
            }
        } else {
            sysRoleDeptMapper.logicDeleteByRoleId(id, UserContext.getUserId());
        }
        log.info("[role] 修改角色 id={} code={} name={} menuIds={} deptIds={}", id, roleCode, roleName,
                req.getMenuIds() == null ? "不改" : String.valueOf(req.getMenuIds().size()),
                dataScope.intValue() == 5
                        ? (req.getDeptIds() == null ? "不改" : String.valueOf(req.getDeptIds().size())) : "清空");
    }

    /**
     * 删除角色（DELETE /api/v1/roles/{id}）：
     * 内置角色（ADMIN / FLOW_ADMIN / EMPLOYEE）禁止删除（40900）；
     * 角色下仍有未删除的 sys_user_role 关联时拒绝并说明人数（40900）；
     * 删除时先把 sys_role_menu 关联逻辑删除，再逻辑删除角色本身。
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void delete(Long id) {
        SysRole exist = id == null ? null : sysRoleMapper.selectById(id);
        if (exist == null) {
            throw new BizException(ResultCode.NOT_FOUND, "角色不存在");
        }
        if (isBuiltin(exist.getRoleCode())) {
            throw new BizException(ResultCode.CONFLICT,
                    "内置角色不能删除：" + exist.getRoleCode() + "（" + exist.getRoleName() + "）");
        }
        QueryWrapper<SysUserRole> usersWrapper = new QueryWrapper<SysUserRole>();
        usersWrapper.eq("role_id", id);
        Long users = sysUserRoleMapper.selectCount(usersWrapper);
        if (users != null && users.longValue() > 0L) {
            throw new BizException(ResultCode.CONFLICT,
                    "该角色下仍有 " + users.longValue() + " 名用户，不能删除");
        }
        Long operatorId = UserContext.getUserId();
        sysRoleMenuMapper.logicDeleteByRoleId(id, operatorId);
        sysRoleDeptMapper.logicDeleteByRoleId(id, operatorId);
        sysRoleMapper.deleteById(id);
        log.info("[role] 逻辑删除角色 id={} code={} name={}", id, exist.getRoleCode(), exist.getRoleName());
    }

    /**
     * 重建角色菜单关联（PUT /api/v1/roles/{id}/menus）：先逻辑删旧关联，再按需保留的 menuIds
     * 逐条「复活旧行或新增」。唯一键 uk_sys_role_menu(role_id, menu_id) 不含 deleted，
     * 直接 INSERT 被逻辑删除的旧行会撞唯一键，故必须复活（见 SysRoleMenuMapper）。
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void assignMenus(Long id, RoleMenuReq req) {
        if (req == null || req.getMenuIds() == null) {
            throw new BizException(ResultCode.PARAM_INVALID,
                    "参数校验失败：menuIds 不能为空（传 [] 表示清空该角色的全部菜单权限）");
        }
        SysRole exist = id == null ? null : sysRoleMapper.selectById(id);
        if (exist == null) {
            throw new BizException(ResultCode.NOT_FOUND, "角色不存在");
        }
        assignMenus(id, req.getMenuIds());
        log.info("[role] 重新分配角色菜单 id={} code={} count={}", id, exist.getRoleCode(), req.getMenuIds().size());
    }

    // ==================== 内部实现 ====================

    /**
     * 重建角色菜单关联：先校验所有 menuId 均指向未删除菜单，再先逻辑删旧关联、逐条复活或新增。
     * 菜单校验放在逻辑删除之前，避免校验失败时产生无谓的写操作（事务也会回滚，这里做双保险）。
     */
    private void assignMenus(Long roleId, List<Long> menuIds) {
        Set<Long> distinct = new LinkedHashSet<Long>();
        for (Long menuId : menuIds) {
            if (menuId != null) {
                distinct.add(menuId);
            }
        }
        if (!distinct.isEmpty()) {
            List<SysMenu> menus = sysMenuMapper.selectBatchIds(distinct);
            Set<Long> existing = new HashSet<Long>();
            for (SysMenu menu : menus) {
                existing.add(menu.getId());
            }
            for (Long menuId : distinct) {
                if (!existing.contains(menuId)) {
                    throw new BizException(ResultCode.PARAM_INVALID,
                            "参数校验失败：菜单不存在或已删除：" + menuId);
                }
            }
        }
        Long operatorId = UserContext.getUserId();
        sysRoleMenuMapper.logicDeleteByRoleId(roleId, operatorId);
        for (Long menuId : distinct) {
            SysRoleMenu existing = sysRoleMenuMapper.selectPairIncludeDeleted(roleId, menuId);
            if (existing != null) {
                sysRoleMenuMapper.revivePair(roleId, menuId, operatorId);
            } else {
                SysRoleMenu relation = new SysRoleMenu();
                relation.setRoleId(roleId);
                relation.setMenuId(menuId);
                sysRoleMenuMapper.insert(relation);
            }
        }
    }

    /**
     * 重建角色自定义部门范围（dataScope=5）：先校验所有 deptId 均指向未删除部门，再先逻辑删旧关联、
     * 逐条「复活旧行或新增」。唯一键 uk_sys_role_dept(role_id, dept_id) 不含 deleted，
     * 直接 INSERT 已逻辑删除的旧行会撞唯一键，故必须复活（与 assignMenus 同口径）。
     * deptIds 允许为空（清空 = 该角色除本人外什么都看不到）。
     */
    private void assignDepts(Long roleId, List<Long> deptIds) {
        Set<Long> distinct = new LinkedHashSet<Long>();
        for (Long deptId : deptIds) {
            if (deptId != null) {
                distinct.add(deptId);
            }
        }
        if (!distinct.isEmpty()) {
            List<SysDept> depts = sysDeptMapper.selectBatchIds(distinct);
            Set<Long> existing = new HashSet<Long>();
            for (SysDept dept : depts) {
                if (dept != null) {
                    existing.add(dept.getId());
                }
            }
            for (Long deptId : distinct) {
                if (!existing.contains(deptId)) {
                    throw new BizException(ResultCode.PARAM_INVALID,
                            "参数校验失败：部门不存在或已删除：" + deptId);
                }
            }
        }
        Long operatorId = UserContext.getUserId();
        sysRoleDeptMapper.logicDeleteByRoleId(roleId, operatorId);
        for (Long deptId : distinct) {
            SysRoleDept existing = sysRoleDeptMapper.selectPairIncludeDeleted(roleId, deptId);
            if (existing != null) {
                sysRoleDeptMapper.revivePair(roleId, deptId, operatorId);
            } else {
                SysRoleDept relation = new SysRoleDept();
                relation.setRoleId(roleId);
                relation.setDeptId(deptId);
                sysRoleDeptMapper.insert(relation);
            }
        }
    }

    private void fill(RoleVO vo, SysRole role) {
        vo.setId(role.getId());
        vo.setRoleCode(role.getRoleCode());
        vo.setRoleName(role.getRoleName());
        vo.setDataScope(role.getDataScope());
        vo.setSortNo(role.getSortNo());
        vo.setStatus(role.getStatus());
        vo.setRemark(role.getRemark());
        vo.setCreatedTime(role.getCreatedTime());
    }

    private boolean isBuiltin(String roleCode) {
        return roleCode != null && BUILTIN_ROLE_CODES.contains(roleCode.trim().toUpperCase());
    }

    /** 角色编码重复（含已逻辑删除行）：明确区分「已存在」与「被已删除记录占用」。 */
    private BizException conflictRoleCode(String roleCode) {
        SysRole occupied = sysRoleMapper.selectByRoleCodeIncludeDeleted(roleCode);
        if (occupied != null && occupied.getDeleted() != null && occupied.getDeleted().intValue() == 1) {
            return new BizException(ResultCode.CONFLICT,
                    "角色编码已存在：" + roleCode
                            + "（该编码被一条已逻辑删除的角色记录占用，唯一键仍生效，无法重复创建；请改用其它编码）");
        }
        return new BizException(ResultCode.CONFLICT, "角色编码已存在：" + roleCode);
    }

    /** dataScope 只允许 1..5（1 全部 / 2 本部门 / 3 本部门及以下 / 4 仅本人 / 5 自定义）。 */
    private void checkDataScope(Integer dataScope) {
        if (dataScope == null || dataScope.intValue() < 1 || dataScope.intValue() > 5) {
            throw new BizException(ResultCode.PARAM_INVALID,
                    "参数校验失败：dataScope 只能为 1~5（1 全部、2 本部门、3 本部门及以下、4 仅本人、5 自定义）");
        }
    }

    /** status 只允许 0 停用 / 1 启用。 */
    private void checkStatus(Integer status) {
        if (status == null || (status.intValue() != 0 && status.intValue() != 1)) {
            throw new BizException(ResultCode.PARAM_INVALID, "参数校验失败：status 只能为 0 或 1");
        }
    }

    private String requireText(String value, String label, int maxLength) {
        if (value == null || value.trim().isEmpty()) {
            throw new BizException(ResultCode.PARAM_INVALID, "参数校验失败：" + label + "不能为空");
        }
        String trimmed = value.trim();
        if (trimmed.length() > maxLength) {
            throw new BizException(ResultCode.PARAM_INVALID,
                    "参数校验失败：" + label + "长度不能超过 " + maxLength + " 个字符");
        }
        return trimmed;
    }

    /** 备注：空白归一为 null（列可空），超长 40001。 */
    private String normalizeRemark(String remark) {
        if (remark == null) {
            return null;
        }
        String trimmed = remark.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        if (trimmed.length() > MAX_REMARK_LENGTH) {
            throw new BizException(ResultCode.PARAM_INVALID,
                    "参数校验失败：备注长度不能超过 " + MAX_REMARK_LENGTH + " 个字符");
        }
        return trimmed;
    }
}
