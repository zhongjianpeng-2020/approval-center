package com.ac.common.directory;

import java.util.Collection;
import java.util.List;

/**
 * 组织/人员只读目录：供流程引擎解析审批人（PLAN 5.3）与发布校验使用。
 * 只暴露查询能力，实现放在 system 包，flow/engine 只依赖本接口，不注入 system 的 Mapper。
 */
public interface UserDirectory {

    /** 按用户 id 批量取「启用且未删除」的用户；不存在的 id 直接忽略。 */
    List<UserRef> findEnabledUsersByIds(Collection<Long> ids);

    /** 按角色编码取该角色下的「启用且未删除」用户。 */
    List<UserRef> findEnabledUsersByRoleCodes(Collection<String> roleCodes);

    /** 从 deptId 开始向上找 sys_dept.leader_id（最多 maxLevels 层），空部门负责人继续向上。 */
    UserRef findDeptLeader(Long deptId, int maxLevels);

    /**
     * BR-08 兜底上溯一级：先取「发起人直属上级的上级」（sys_user.leader_id 链），
     * 再退化为「上级部门的负责人」；都取不到返回 null。
     */
    UserRef findEscalatedApprover(Long initiatorId, Long deptId, int maxLevels);

    /**
     * 用户状态：1 启用 / 0 停用；用户不存在（含已逻辑删除）返回 null。
     * 与 existsUser 的区别在于能区分「不存在 → 40400」与「已停用 → 40102」两种拒绝原因。
     */
    Integer userStatus(Long id);

    /** 用户存在且启用。 */
    boolean existsUser(Long id);

    /** 角色编码存在。 */
    boolean existsRole(String roleCode);

    /**
     * LEADER_LEVEL 规则：从 initiatorId 出发沿 sys_user.leader_id 向上走 level 步
     * （level=1 为直属上级，2 为上级的上级），返回第 level 级主管；链路断开或超出边界返回 null。
     */
    UserRef findLeaderLevel(Long initiatorId, int level);

    /**
     * DEPT_MEMBER 规则：按部门 id 取该部门的启用用户。
     * 口径固定为「仅本部门」，不递归子部门（子部门审批请为本部门单独配置一条 DEPT_MEMBER 规则）。
     */
    List<UserRef> findEnabledUsersByDeptIds(Collection<Long> deptIds);

    /** FORM_FIELD 规则：按姓名精确匹配启用用户（姓名大小写不敏感，去首尾空白）。 */
    List<UserRef> findEnabledUsersByRealNames(Collection<String> realNames);

    /** SELF_SELECT 规则候选范围为空时的兜底候选：全部启用用户。 */
    List<UserRef> findAllEnabledUsers();

    /** 部门存在（发布期 DEPT_MEMBER 校验用）。 */
    boolean existsDept(Long deptId);
}
