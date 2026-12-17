package com.ac.system.service.impl;

import com.ac.common.security.CurrentUser;
import com.ac.common.security.UserContext;
import com.ac.common.web.BizException;
import com.ac.common.web.ResultCode;
import com.ac.system.dto.MenuSaveReq;
import com.ac.system.dto.MenuTreeVO;
import com.ac.system.entity.SysMenu;
import com.ac.system.entity.SysRoleMenu;
import com.ac.system.entity.SysUserRole;
import com.ac.system.mapper.SysMenuMapper;
import com.ac.system.mapper.SysRoleMenuMapper;
import com.ac.system.mapper.SysUserRoleMapper;
import com.ac.system.service.MenuService;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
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
 * 菜单实现：
 * - tree()：全量菜单树（含按钮 F），system:menu:list 使用；
 * - routers()：当前用户可见的路由树（只含目录 M 与菜单 C），ADMIN 通配全量；
 * - create / update / delete：菜单维护，写操作全部走 MyBatis-Plus 逻辑删除。
 */
@Service
public class MenuServiceImpl implements MenuService {

    private static final Logger log = LoggerFactory.getLogger(MenuServiceImpl.class);

    /** 根菜单：parent_id = 0。 */
    private static final long ROOT_PARENT_ID = 0L;

    /** 与 db schema 的列长度一致，超长在业务层返回 40001，不让数据库抛 50000。 */
    private static final int MAX_NAME_LENGTH = 50;
    private static final int MAX_PATH_LENGTH = 200;
    private static final int MAX_PERM_LENGTH = 100;
    private static final int MAX_ICON_LENGTH = 50;

    /** 成环检测向上回溯的最大层数（防御脏数据造成的死循环，正常菜单层级远小于该值）。 */
    private static final int MAX_MENU_DEPTH = 64;

    private final SysMenuMapper sysMenuMapper;
    private final SysUserRoleMapper sysUserRoleMapper;
    private final SysRoleMenuMapper sysRoleMenuMapper;

    public MenuServiceImpl(SysMenuMapper sysMenuMapper, SysUserRoleMapper sysUserRoleMapper,
                           SysRoleMenuMapper sysRoleMenuMapper) {
        this.sysMenuMapper = sysMenuMapper;
        this.sysUserRoleMapper = sysUserRoleMapper;
        this.sysRoleMenuMapper = sysRoleMenuMapper;
    }

    @Override
    public List<MenuTreeVO> tree() {
        List<SysMenu> menus = sysMenuMapper.selectList(new QueryWrapper<SysMenu>()
                .orderByAsc("sort_no").orderByAsc("id"));
        return buildTree(menus);
    }

    @Override
    public List<MenuTreeVO> routers() {
        CurrentUser currentUser = UserContext.get();
        if (currentUser == null) {
            throw new BizException(ResultCode.UNAUTHORIZED);
        }
        List<SysMenu> menus;
        if (currentUser.getPerms() != null && currentUser.getPerms().contains(LoginUserServiceImpl.WILDCARD)) {
            menus = sysMenuMapper.selectList(new QueryWrapper<SysMenu>()
                    .eq("status", Integer.valueOf(1))
                    .orderByAsc("sort_no").orderByAsc("id"));
        } else {
            List<SysUserRole> userRoles = sysUserRoleMapper.selectList(
                    new QueryWrapper<SysUserRole>().eq("user_id", currentUser.getId()));
            Set<Long> roleIds = new LinkedHashSet<Long>();
            for (SysUserRole relation : userRoles) {
                if (relation.getRoleId() != null) {
                    roleIds.add(relation.getRoleId());
                }
            }
            Set<Long> menuIds = new LinkedHashSet<Long>();
            if (!roleIds.isEmpty()) {
                List<SysRoleMenu> roleMenus = sysRoleMenuMapper.selectList(
                        new QueryWrapper<SysRoleMenu>().in("role_id", roleIds));
                for (SysRoleMenu relation : roleMenus) {
                    if (relation.getMenuId() != null) {
                        menuIds.add(relation.getMenuId());
                    }
                }
            }
            menus = new ArrayList<SysMenu>();
            if (!menuIds.isEmpty()) {
                List<SysMenu> authorized = sysMenuMapper.selectBatchIds(menuIds);
                for (SysMenu menu : authorized) {
                    if (menu.getStatus() != null && menu.getStatus().intValue() == 1) {
                        menus.add(menu);
                    }
                }
            }
        }
        List<SysMenu> visible = new ArrayList<SysMenu>();
        for (SysMenu menu : menus) {
            // 路由树只要目录与菜单，按钮 F 不产生路由；visible=0 表示菜单管理里被隐藏的菜单，侧边栏同步不返回
            if ("F".equalsIgnoreCase(menu.getMenuType())) {
                continue;
            }
            if (menu.getVisible() != null && menu.getVisible().intValue() == 0) {
                continue;
            }
            visible.add(menu);
        }
        visible.sort((a, b) -> {
            int sa = a.getSortNo() == null ? 0 : a.getSortNo().intValue();
            int sb = b.getSortNo() == null ? 0 : b.getSortNo().intValue();
            if (sa != sb) {
                return Integer.compare(sa, sb);
            }
            long ia = a.getId() == null ? 0L : a.getId().longValue();
            long ib = b.getId() == null ? 0L : b.getId().longValue();
            return Long.compare(ia, ib);
        });
        return buildTree(visible);
    }

    /**
     * 新增菜单（POST /api/v1/menus）：
     * menuName 必填；menuType 只能是 M/C/F；parentId 为 0 或必须存在（防环：新增不可能成环）；
     * C 类型 path 必填；F 类型 perm 必填；M 类型 path 可选；visible / status 缺省 1，sortNo 缺省 0。
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public Long create(MenuSaveReq req) {
        if (req == null) {
            throw new BizException(ResultCode.PARAM_INVALID, "参数校验失败：请求体不能为空");
        }
        String menuName = requireText(req.getMenuName(), "菜单名称", MAX_NAME_LENGTH);
        String menuType = requireMenuType(req.getMenuType());
        Long parentId = req.getParentId() == null ? Long.valueOf(ROOT_PARENT_ID) : req.getParentId();
        checkParent(parentId, null);
        String path = normalizeOptionalText(req.getPath(), "路由地址", MAX_PATH_LENGTH);
        String perm = normalizeOptionalText(req.getPerm(), "权限标识", MAX_PERM_LENGTH);
        String icon = normalizeOptionalText(req.getIcon(), "图标", MAX_ICON_LENGTH);
        checkTypeRequirements(menuType, path, perm);
        Integer visible = req.getVisible() == null ? Integer.valueOf(1) : req.getVisible();
        checkFlag(visible, "visible");
        Integer status = req.getStatus() == null ? Integer.valueOf(1) : req.getStatus();
        checkFlag(status, "status");

        SysMenu menu = new SysMenu();
        menu.setParentId(parentId);
        menu.setMenuName(menuName);
        menu.setMenuType(menuType);
        menu.setPath(path);
        menu.setPerm(perm);
        menu.setIcon(icon);
        menu.setSortNo(req.getSortNo() == null ? Integer.valueOf(0) : req.getSortNo());
        menu.setVisible(visible);
        menu.setStatus(status);
        sysMenuMapper.insert(menu);
        log.info("[menu] 新增菜单 id={} name={} type={} parentId={}", menu.getId(), menuName, menuType, parentId);
        return menu.getId();
    }

    /**
     * 修改菜单（PUT /api/v1/menus/{id}）：字段不传（null）= 不改；path / perm / icon 传 "" 表示显式清空；
     * parentId 允许不改；校验与新增一致，并额外做防环：不能把自己挂到自己（40001）或自己的子孙下（40001）。
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void update(Long id, MenuSaveReq req) {
        SysMenu exist = id == null ? null : sysMenuMapper.selectById(id);
        if (exist == null) {
            throw new BizException(ResultCode.NOT_FOUND, "菜单不存在");
        }
        if (req == null) {
            throw new BizException(ResultCode.PARAM_INVALID, "参数校验失败：请求体不能为空");
        }
        String menuName = req.getMenuName() == null
                ? exist.getMenuName() : requireText(req.getMenuName(), "菜单名称", MAX_NAME_LENGTH);
        String menuType = req.getMenuType() == null
                ? exist.getMenuType() : requireMenuType(req.getMenuType());
        Long parentId = req.getParentId() == null ? exist.getParentId() : req.getParentId();
        Long normalizedParent = parentId == null ? Long.valueOf(ROOT_PARENT_ID) : parentId;
        checkParent(normalizedParent, id);
        String path = req.getPath() == null
                ? exist.getPath() : normalizeOptionalText(req.getPath(), "路由地址", MAX_PATH_LENGTH);
        String perm = req.getPerm() == null
                ? exist.getPerm() : normalizeOptionalText(req.getPerm(), "权限标识", MAX_PERM_LENGTH);
        String icon = req.getIcon() == null
                ? exist.getIcon() : normalizeOptionalText(req.getIcon(), "图标", MAX_ICON_LENGTH);
        checkTypeRequirements(menuType, path, perm);
        Integer visible = req.getVisible() == null ? exist.getVisible() : req.getVisible();
        checkFlag(visible, "visible");
        Integer status = req.getStatus() == null ? exist.getStatus() : req.getStatus();
        checkFlag(status, "status");
        Integer sortNo = req.getSortNo() == null ? exist.getSortNo() : req.getSortNo();

        SysMenu update = new SysMenu();
        update.setId(id);
        update.setParentId(normalizedParent);
        update.setMenuName(menuName);
        update.setMenuType(menuType);
        if (path != null) {
            update.setPath(path);
        }
        if (perm != null) {
            update.setPerm(perm);
        }
        if (icon != null) {
            update.setIcon(icon);
        }
        update.setSortNo(sortNo);
        update.setVisible(visible);
        update.setStatus(status);

        // 需要「显式置空」的可空列（path / perm / icon）走 UpdateWrapper：MyBatis-Plus 默认忽略实体里的 null 字段
        UpdateWrapper<SysMenu> wrapper = new UpdateWrapper<SysMenu>();
        wrapper.eq("id", id);
        if (path == null) {
            wrapper.set("path", null);
        }
        if (perm == null) {
            wrapper.set("perm", null);
        }
        if (icon == null) {
            wrapper.set("icon", null);
        }
        sysMenuMapper.update(update, wrapper);
        log.info("[menu] 修改菜单 id={} name={} type={} parentId={}", id, menuName, menuType, normalizedParent);
    }

    /**
     * 删除菜单（DELETE /api/v1/menus/{id}）：逻辑删除（@TableLogic）。
     * 有子菜单时拒绝并说明原因（40900）；同时逻辑删除 sys_role_menu 中引用它的关联。
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void delete(Long id) {
        SysMenu exist = id == null ? null : sysMenuMapper.selectById(id);
        if (exist == null) {
            throw new BizException(ResultCode.NOT_FOUND, "菜单不存在");
        }
        QueryWrapper<SysMenu> childrenWrapper = new QueryWrapper<SysMenu>();
        childrenWrapper.eq("parent_id", id);
        Long children = sysMenuMapper.selectCount(childrenWrapper);
        if (children != null && children.longValue() > 0L) {
            throw new BizException(ResultCode.CONFLICT,
                    "该菜单下仍有 " + children.longValue() + " 个子菜单，不能删除");
        }
        Long operatorId = UserContext.getUserId();
        sysRoleMenuMapper.logicDeleteByMenuId(id, operatorId);
        sysMenuMapper.deleteById(id);
        log.info("[menu] 逻辑删除菜单 id={} name={} type={}", id, exist.getMenuName(), exist.getMenuType());
    }

    // ==================== 校验辅助 ====================

    /**
     * 上级菜单校验：0 为根；否则必须存在且未逻辑删除。
     * 传入 selfId（修改场景）时额外做成环检测：自己不行，从新上级向上回溯遇到自己（即挂到自己的子孙下）也不行。
     */
    private void checkParent(Long parentId, Long selfId) {
        Long normalized = parentId == null ? Long.valueOf(ROOT_PARENT_ID) : parentId;
        if (normalized.longValue() == ROOT_PARENT_ID) {
            return;
        }
        if (selfId != null && normalized.equals(selfId)) {
            throw new BizException(ResultCode.PARAM_INVALID,
                    "参数校验失败：上级菜单不能是自己（不能把菜单挂到自己的子孙菜单下）");
        }
        SysMenu parent = sysMenuMapper.selectById(normalized);
        if (parent == null) {
            throw new BizException(ResultCode.PARAM_INVALID, "参数校验失败：上级菜单不存在或已删除：" + normalized);
        }
        if (selfId == null) {
            return;
        }
        Long cursor = parent.getId();
        int depth = 0;
        while (cursor != null && cursor.longValue() != ROOT_PARENT_ID && depth++ < MAX_MENU_DEPTH) {
            if (cursor.equals(selfId)) {
                throw new BizException(ResultCode.PARAM_INVALID,
                        "参数校验失败：不能把菜单挂到自己的子孙菜单下");
            }
            SysMenu node = sysMenuMapper.selectById(cursor);
            cursor = node == null ? Long.valueOf(ROOT_PARENT_ID) : node.getParentId();
        }
    }

    /** menuType 只能是 M（目录）/ C（菜单）/ F（按钮）。 */
    private String requireMenuType(String menuType) {
        if (menuType == null || menuType.trim().isEmpty()) {
            throw new BizException(ResultCode.PARAM_INVALID, "参数校验失败：菜单类型不能为空");
        }
        String normalized = menuType.trim().toUpperCase();
        if (!"M".equals(normalized) && !"C".equals(normalized) && !"F".equals(normalized)) {
            throw new BizException(ResultCode.PARAM_INVALID,
                    "参数校验失败：menuType 只能为 M（目录）/ C（菜单）/ F（按钮）");
        }
        return normalized;
    }

    /** 类型必填项：C 必须有 path；F 必须有 perm；M 的 path 可选。 */
    private void checkTypeRequirements(String menuType, String path, String perm) {
        if ("C".equals(menuType) && path == null) {
            throw new BizException(ResultCode.PARAM_INVALID, "参数校验失败：菜单类型 C 必须填写路由地址 path");
        }
        if ("F".equals(menuType) && perm == null) {
            throw new BizException(ResultCode.PARAM_INVALID, "参数校验失败：按钮类型 F 必须填写权限标识 perm");
        }
    }

    /** visible / status 只允许 0 / 1。 */
    private void checkFlag(Integer value, String label) {
        if (value == null || (value.intValue() != 0 && value.intValue() != 1)) {
            throw new BizException(ResultCode.PARAM_INVALID,
                    "参数校验失败：" + label + " 只能为 0 或 1");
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

    /** 可空文本：空白归一为 null（列可空），超长 40001。 */
    private String normalizeOptionalText(String value, String label, int maxLength) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        if (trimmed.length() > maxLength) {
            throw new BizException(ResultCode.PARAM_INVALID,
                    "参数校验失败：" + label + "长度不能超过 " + maxLength + " 个字符");
        }
        return trimmed;
    }

    private List<MenuTreeVO> buildTree(List<SysMenu> menus) {
        Map<Long, MenuTreeVO> index = new LinkedHashMap<Long, MenuTreeVO>();
        for (SysMenu menu : menus) {
            MenuTreeVO vo = new MenuTreeVO();
            vo.setId(menu.getId());
            vo.setParentId(menu.getParentId());
            vo.setMenuName(menu.getMenuName());
            vo.setMenuType(menu.getMenuType());
            vo.setPath(menu.getPath());
            vo.setPerm(menu.getPerm());
            vo.setIcon(menu.getIcon());
            vo.setSortNo(menu.getSortNo());
            vo.setVisible(menu.getVisible());
            vo.setStatus(menu.getStatus());
            index.put(menu.getId(), vo);
        }
        List<MenuTreeVO> roots = new ArrayList<MenuTreeVO>();
        for (SysMenu menu : menus) {
            MenuTreeVO vo = index.get(menu.getId());
            MenuTreeVO parent = menu.getParentId() == null ? null : index.get(menu.getParentId());
            if (parent == null) {
                roots.add(vo);
            } else {
                parent.getChildren().add(vo);
            }
        }
        return roots;
    }
}
