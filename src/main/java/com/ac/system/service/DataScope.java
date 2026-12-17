package com.ac.system.service;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * 当前登录用户的有效数据范围（需求 9.2 的解析结果，不可变对象）。
 *
 * <p>语义：</p>
 * <ul>
 *   <li>all=true：管理员（perms 含 "*"）或任一启用角色 data_scope=1，全部可见；</li>
 *   <li>deptIds：合并后的部门范围（data_scope=2 本人部门、3 本人部门及全部子孙部门、
 *       5 该角色 sys_role_dept 的部门），并集；</li>
 *   <li>selfOnly=true：没有任何角色配置了部门范围（全部是 4 或没有角色），只可见本人；</li>
 *   <li>canSee：ALL 放行；或 userId 是当前用户本人；或实例/用户所属部门落在 deptIds 中。</li>
 * </ul>
 *
 * <p>注意：data_scope=5 且 deptIds 为空表示「除本人外什么都看不到」，此时 selfOnly=false
 * （角色确实配置了部门范围，只是范围为空），但 canSee 的可见结果与仅本人一致。</p>
 */
public final class DataScope {

    private final boolean all;

    private final Set<Long> deptIds;

    private final boolean selfOnly;

    private DataScope(boolean all, Set<Long> deptIds, boolean selfOnly) {
        this.all = all;
        this.deptIds = deptIds == null
                ? Collections.<Long>emptySet()
                : Collections.unmodifiableSet(new LinkedHashSet<Long>(deptIds));
        this.selfOnly = selfOnly;
    }

    /** 不受限（管理员 / 任一角色 data_scope=1）。 */
    public static DataScope all() {
        return new DataScope(true, Collections.<Long>emptySet(), false);
    }

    /** 仅本人：没有任何角色配置部门范围（所有角色都是 4，或用户没有启用角色）。 */
    public static DataScope onlySelf() {
        return new DataScope(false, Collections.<Long>emptySet(), true);
    }

    /** 有部门范围：按 deptIds 并集 + 本人可见。deptIds 可以为空（如 scope=5 未选部门）。 */
    public static DataScope ofDepts(Set<Long> deptIds) {
        return new DataScope(false, deptIds, false);
    }

    public boolean isAll() {
        return all;
    }

    /** 合并后的部门范围（不可变集合；ALL 或仅本人时为空集）。 */
    public Set<Long> deptIds() {
        return deptIds;
    }

    /** 是否退化为「仅本人」：没有任何角色配置了部门范围（2/3/5）。 */
    public boolean selfOnly() {
        return selfOnly;
    }

    /**
     * 是否可见某条记录：
     * ALL 直接放行；记录归属人（用户 id / 实例发起人）是当前用户本人放行；
     * 记录所属部门在 deptIds 中放行。三类参与人优先级由调用方在调用本方法之前单独判断。
     */
    public boolean canSee(Long deptId, Long userId, Long currentUserId) {
        if (all) {
            return true;
        }
        if (userId != null && currentUserId != null && userId.equals(currentUserId)) {
            return true;
        }
        return deptId != null && deptIds.contains(deptId);
    }
}
