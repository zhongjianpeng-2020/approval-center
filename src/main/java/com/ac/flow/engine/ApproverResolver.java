package com.ac.flow.engine;

import com.ac.common.directory.UserDirectory;
import com.ac.common.directory.UserRef;
import com.ac.common.util.JsonUtils;
import com.ac.common.web.BizException;
import com.ac.common.web.ResultCode;
import com.ac.flow.instance.entity.FlowInstance;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 审批人解析（PLAN 5.3）：8 种规则，结果为去重后的启用用户。
 *
 * <p>规则与确切语义：</p>
 * <ul>
 *   <li>USER：values=[userId...]，取这些启用用户；</li>
 *   <li>ROLE：values=[roleCode...]，取这些角色下全部启用用户；</li>
 *   <li>DEPT_LEADER：values 忽略，从实例 deptId 起向上找 sys_dept.leader_id（最多 5 层）；</li>
 *   <li>INITIATOR：values 忽略，取发起人本人；</li>
 *   <li>LEADER_LEVEL：values=["N"]（N=1..5），沿 sys_user.leader_id 从发起人向上走 N 步（1=直属上级）；</li>
 *   <li>DEPT_MEMBER：values=[deptId...]，取这些部门的启用用户，口径固定为「仅本部门，不含子部门」；</li>
 *   <li>FORM_FIELD：values=[fieldKey]，取实例 form_data 中该字段的值（V1 人员控件存姓名文本，可逗号分隔多人），
 *       按姓名精确匹配启用用户；匹配不到任何人直接抛 61006（不走上溯兜底），msg 指出字段与值；</li>
 *   <li>SELF_SELECT：values=[候选 userId...]（为空=全部启用用户），实际取发起时 approverSelections[nodeCode]；
 *       未提供/为空 → 61010（发起时未选择审批人）；选择不在候选范围或已停用 → 61006。</li>
 * </ul>
 *
 * <p>BR-08「审批人解析结果为空时按兜底策略处理，禁止静默挂起」落地为：</p>
 * 1) 剔除发起人本人（禁止自审，例如技术部负责人张雷自己发起请假）；
 * 2) 剔除后为空 → 上溯一级（发起人直属上级的上级 / 上级部门负责人）；
 * 3) 仍然为空 → 兜底系统管理员 admin（1001），并打 WARN 留痕；
 * 4) 连兜底管理员都取不到（被停用或删除）才抛 61006，绝不静默挂起。
 * <p>注意：FORM_FIELD（字段值匹配不到人）与 SELF_SELECT（发起时没选人）是「用户意图明确但解析失败」，
 * 直接抛对应错误码，不做 BR-08 兜底，否则会把「填错名字/忘记选人」悄悄变成 admin 审批。</p>
 */
@Component
public class ApproverResolver {

    private static final Logger log = LoggerFactory.getLogger(ApproverResolver.class);
    private static final int MAX_DEPT_LEVELS = 5;
    private static final int MAX_LEADER_LEVEL = 5;
    /** BR-08 兜底审批人：系统管理员 admin（data.sql 固定 id=1001）。 */
    private static final long FALLBACK_ADMIN_ID = 1001L;

    private final UserDirectory userDirectory;

    public ApproverResolver(UserDirectory userDirectory) {
        this.userDirectory = userDirectory;
    }

    public List<UserRef> resolve(ApproverRule rule, FlowInstance instance, String nodeCode) {
        if (rule == null || rule.getRuleType() == null || rule.getRuleType().trim().isEmpty()) {
            throw empty(nodeCode, "未配置审批人规则");
        }
        String ruleType = rule.getRuleType().trim().toUpperCase();
        List<UserRef> users = resolveByRule(rule, ruleType, instance, nodeCode, false);
        if ("LEADER_LEVEL".equals(ruleType) && users.isEmpty()) {
            log.warn("[approver] 节点 {} LEADER_LEVEL=「{}」上溯不到有效主管（发起人 {}），按 BR-08 兜底",
                    nodeCode, firstValue(rule), instance.getInitiatorId());
        }
        Map<Long, UserRef> deduped = new LinkedHashMap<Long, UserRef>();
        for (UserRef user : users) {
            if (user != null && user.getId() != null) {
                deduped.put(user.getId(), user);
            }
        }
        // BR-08 第 1 步：剔除发起人本人，禁止自审
        Long initiatorId = instance.getInitiatorId();
        List<UserRef> candidates = new ArrayList<UserRef>();
        UserRef excludedSelf = null;
        for (UserRef user : deduped.values()) {
            if (initiatorId != null && initiatorId.equals(user.getId())) {
                excludedSelf = user;
                continue;
            }
            candidates.add(user);
        }
        if (!candidates.isEmpty()) {
            return candidates;
        }
        // BR-08 第 2 步：剔除后为空 → 上溯一级
        UserRef escalated = userDirectory.findEscalatedApprover(initiatorId, instance.getDeptId(), MAX_DEPT_LEVELS);
        if (escalated != null && escalated.getId() != null
                && (initiatorId == null || !initiatorId.equals(escalated.getId()))) {
            log.warn("[approver] 节点 {} 审批人仅剩发起人 {}({})，按 BR-08 剔除自审并上溯一级到 {}({})",
                    nodeCode, initiatorId, nameOf(excludedSelf), escalated.getId(), escalated.getRealName());
            return Collections.singletonList(escalated);
        }
        // BR-08 第 3 步：仍然为空 → 兜底 admin
        List<UserRef> fallback = userDirectory.findEnabledUsersByIds(Collections.singletonList(FALLBACK_ADMIN_ID));
        if (fallback != null && !fallback.isEmpty()) {
            log.warn("[approver] 节点 {} 审批人解析为空（发起人 {}，已剔除自审且无上级可上溯），按 BR-08 兜底到 admin({})",
                    nodeCode, initiatorId, FALLBACK_ADMIN_ID);
            return new ArrayList<UserRef>(fallback);
        }
        throw empty(nodeCode, "未解析到有效审批人（已剔除发起人，且兜底 admin 不可用）");
    }

    /**
     * 抄送人解析（nodeType=cc）：与审批人解析的差异是三条——
     * 1) 抄送人可以包含发起人本人（抄送不是审批，不存在「自审」问题）；
     * 2) 允许解析结果为空（无人可抄送 → 调用方直接跳过，绝不阻塞流程），因此不做 BR-08 上溯与 admin 兜底；
     * 3) 规则缺失或规则类型不受支持时返回空集合并留 WARN，同样不阻塞流转。
     */
    public List<UserRef> resolveCc(ApproverRule rule, FlowInstance instance, String nodeCode) {
        if (rule == null || rule.getRuleType() == null || rule.getRuleType().trim().isEmpty()) {
            log.info("[cc] 抄送节点 {} 未配置 approverRule，按无人抄送跳过", nodeCode);
            return new ArrayList<UserRef>();
        }
        String ruleType = rule.getRuleType().trim().toUpperCase();
        if (!SUPPORTED_RULE_TYPES.contains(ruleType)) {
            log.warn("[cc] 抄送节点 {} 的规则类型不受支持：{}，按无人抄送跳过", nodeCode, ruleType);
            return new ArrayList<UserRef>();
        }
        List<UserRef> users = resolveByRule(rule, ruleType, instance, nodeCode, true);
        Map<Long, UserRef> deduped = new LinkedHashMap<Long, UserRef>();
        for (UserRef user : users) {
            if (user != null && user.getId() != null) {
                deduped.put(user.getId(), user);
            }
        }
        if (deduped.isEmpty()) {
            log.info("[cc] 抄送节点 {} 未解析到抄送人，按无人抄送跳过", nodeCode);
            return new ArrayList<UserRef>();
        }
        return new ArrayList<UserRef>(deduped.values());
    }

    /** 全部受支持的规则类型（发布期 FlowDslValidator 的白名单与此保持一致）。 */
    private static final Set<String> SUPPORTED_RULE_TYPES = new HashSet<String>(java.util.Arrays.asList(
            "USER", "ROLE", "DEPT_LEADER", "INITIATOR",
            "LEADER_LEVEL", "DEPT_MEMBER", "FORM_FIELD", "SELF_SELECT"));

    /**
     * 按规则取原始候选（未去重、未剔除发起人、未兜底）。
     * forCc=true 时对「解析不到人」一律降级为空集合 + WARN，绝不阻塞流程。
     */
    private List<UserRef> resolveByRule(ApproverRule rule, String ruleType, FlowInstance instance,
                                        String nodeCode, boolean forCc) {
        List<UserRef> users = new ArrayList<UserRef>();
        if ("USER".equals(ruleType)) {
            List<Long> ids = new ArrayList<Long>();
            if (rule.getValues() != null) {
                for (String value : rule.getValues()) {
                    Long id = parseLong(value);
                    if (id != null) {
                        ids.add(id);
                    }
                }
            }
            users = userDirectory.findEnabledUsersByIds(ids);
        } else if ("ROLE".equals(ruleType)) {
            List<String> roles = new ArrayList<String>();
            if (rule.getValues() != null) {
                for (String value : rule.getValues()) {
                    if (value != null && !value.trim().isEmpty()) {
                        roles.add(value.trim());
                    }
                }
            }
            users = userDirectory.findEnabledUsersByRoleCodes(roles);
        } else if ("DEPT_LEADER".equals(ruleType)) {
            UserRef leader = userDirectory.findDeptLeader(instance.getDeptId(), MAX_DEPT_LEVELS);
            if (leader != null) {
                users.add(leader);
            }
        } else if ("INITIATOR".equals(ruleType)) {
            List<Long> ids = new ArrayList<Long>();
            ids.add(instance.getInitiatorId());
            users = userDirectory.findEnabledUsersByIds(ids);
        } else if ("LEADER_LEVEL".equals(ruleType)) {
            users = resolveByLeaderLevel(rule, instance, nodeCode, forCc);
        } else if ("DEPT_MEMBER".equals(ruleType)) {
            List<Long> deptIds = new ArrayList<Long>();
            if (rule.getValues() != null) {
                for (String value : rule.getValues()) {
                    Long deptId = parseLong(value);
                    if (deptId != null) {
                        deptIds.add(deptId);
                    }
                }
            }
            if (!deptIds.isEmpty()) {
                users = userDirectory.findEnabledUsersByDeptIds(deptIds);
            }
        } else if ("FORM_FIELD".equals(ruleType)) {
            users = resolveByFormField(rule, instance, nodeCode, forCc);
        } else if ("SELF_SELECT".equals(ruleType)) {
            users = resolveBySelfSelect(rule, instance, nodeCode, forCc);
        } else {
            if (forCc) {
                log.warn("[cc] 抄送节点 {} 的规则类型不受支持：{}，按无人抄送跳过", nodeCode, ruleType);
                return new ArrayList<UserRef>();
            }
            throw empty(nodeCode, "不支持的审批人规则 " + ruleType);
        }
        return users == null ? new ArrayList<UserRef>() : users;
    }

    /** LEADER_LEVEL：values 必须恰好 1 个 1..5 的层级；解析不到返回空集合（由 BR-08 兜底并打 WARN）。 */
    private List<UserRef> resolveByLeaderLevel(ApproverRule rule, FlowInstance instance, String nodeCode, boolean forCc) {
        String rawLevel = firstValue(rule);
        Long level = parseLong(rawLevel);
        if (level == null || level.longValue() < 1L || level.longValue() > MAX_LEADER_LEVEL) {
            if (forCc) {
                log.warn("[cc] 抄送节点 {} 的 LEADER_LEVEL 层级值非法：{}，按无人抄送跳过", nodeCode, rawLevel);
                return new ArrayList<UserRef>();
            }
            throw empty(nodeCode, "LEADER_LEVEL 层级值非法（应为 1.." + MAX_LEADER_LEVEL + "）：" + rawLevel);
        }
        UserRef leader = userDirectory.findLeaderLevel(instance.getInitiatorId(), level.intValue());
        List<UserRef> users = new ArrayList<UserRef>();
        if (leader != null) {
            users.add(leader);
        } else {
            log.warn("[approver] 节点 {} 从发起人 {} 上溯第 {} 级主管失败（链路断或已停用），进入 BR-08 兜底",
                    nodeCode, instance.getInitiatorId(), level);
        }
        return users;
    }

    /** FORM_FIELD：取 form_data 中字段值（姓名文本，支持逗号/顿号分隔多人），按姓名精确匹配启用用户。 */
    private List<UserRef> resolveByFormField(ApproverRule rule, FlowInstance instance, String nodeCode, boolean forCc) {
        String fieldKey = firstValue(rule);
        if (fieldKey == null) {
            if (forCc) {
                log.warn("[cc] 抄送节点 {} 的 FORM_FIELD 规则缺少字段 key，按无人抄送跳过", nodeCode);
                return new ArrayList<UserRef>();
            }
            throw empty(nodeCode, "FORM_FIELD 规则缺少字段 key");
        }
        Map<String, Object> formData = JsonUtils.parseMap(instance.getFormDataJson());
        Object raw = formData.get(fieldKey);
        if (raw == null) {
            raw = formData.get(fieldKey.trim());
        }
        List<String> names = splitNames(raw);
        if (names.isEmpty()) {
            if (forCc) {
                log.warn("[cc] 抄送节点 {} 的 FORM_FIELD 字段 {} 值为空，按无人抄送跳过", nodeCode, fieldKey);
                return new ArrayList<UserRef>();
            }
            throw empty(nodeCode, "FORM_FIELD 字段 " + fieldKey + " 的值为空，无法解析审批人");
        }
        List<UserRef> matched = userDirectory.findEnabledUsersByRealNames(names);
        if (matched == null || matched.isEmpty()) {
            if (forCc) {
                log.warn("[cc] 抄送节点 {} 的 FORM_FIELD 字段 {} 值「{}」未匹配到任何启用用户，按无人抄送跳过",
                        nodeCode, fieldKey, joinNames(names));
                return new ArrayList<UserRef>();
            }
            throw empty(nodeCode, "FORM_FIELD 字段 " + fieldKey + " 的值「" + joinNames(names)
                    + "」未匹配到任何启用用户（按姓名精确匹配）");
        }
        return matched;
    }

    /** SELF_SELECT：候选范围 = values（为空则全部启用用户），实际取发起时 approverSelections[nodeCode]。 */
    private List<UserRef> resolveBySelfSelect(ApproverRule rule, FlowInstance instance, String nodeCode, boolean forCc) {
        List<Long> candidateIds = new ArrayList<Long>();
        if (rule.getValues() != null) {
            for (String value : rule.getValues()) {
                Long id = parseLong(value);
                if (id != null) {
                    candidateIds.add(id);
                }
            }
        }
        List<Long> selectedIds = selectedApproverIds(instance, nodeCode);
        if (selectedIds.isEmpty()) {
            if (forCc) {
                log.warn("[cc] 抄送节点 {} 为 SELF_SELECT 但发起时未选择审批人，按无人抄送跳过", nodeCode);
                return new ArrayList<UserRef>();
            }
            throw notChosen(nodeCode, candidateIds);
        }
        List<UserRef> selected = userDirectory.findEnabledUsersByIds(selectedIds);
        if (selected == null || selected.isEmpty()) {
            if (forCc) {
                log.warn("[cc] 抄送节点 {} 发起时选择的抄送人均已失效，按无人抄送跳过", nodeCode);
                return new ArrayList<UserRef>();
            }
            throw empty(nodeCode, "发起时选择的审批人均已失效或不存在：" + selectedIds);
        }
        if (!candidateIds.isEmpty()) {
            Set<Long> allowed = new HashSet<Long>(candidateIds);
            for (UserRef user : selected) {
                if (user != null && user.getId() != null && !allowed.contains(user.getId())) {
                    throw empty(nodeCode, "发起时选择的审批人 " + user.getId() + "(" + user.getRealName()
                            + ") 不在该节点的候选范围 " + candidateIds + " 内");
                }
            }
        }
        return selected;
    }

    /** 读取实例上的 approverSelections[nodeCode]（发起时落库的选择快照）。 */
    private List<Long> selectedApproverIds(FlowInstance instance, String nodeCode) {
        List<Long> ids = new ArrayList<Long>();
        if (instance == null || nodeCode == null) {
            return ids;
        }
        String json = instance.getApproverSelectionsJson();
        if (json == null || json.trim().isEmpty()) {
            return ids;
        }
        Map<String, Object> selections;
        try {
            selections = JsonUtils.parseMap(json);
        } catch (RuntimeException e) {
            log.warn("[approver] 实例 {} 的 approverSelections 不是合法 JSON，按未选择处理", instance.getId());
            return ids;
        }
        Object value = selections.get(nodeCode);
        if (!(value instanceof List)) {
            return ids;
        }
        for (Object item : (List<?>) value) {
            Long id = parseLong(item == null ? null : String.valueOf(item));
            if (id != null) {
                ids.add(id);
            }
        }
        return ids;
    }

    /** 人员控件文本 → 姓名列表：支持逗号、中文逗号、分号、顿号分隔；数组值逐项取。 */
    private List<String> splitNames(Object raw) {
        List<String> names = new ArrayList<String>();
        if (raw == null) {
            return names;
        }
        if (raw instanceof List) {
            for (Object item : (List<?>) raw) {
                String name = item == null ? null : String.valueOf(item).trim();
                if (name != null && !name.isEmpty() && !names.contains(name)) {
                    names.add(name);
                }
            }
            return names;
        }
        String text = String.valueOf(raw).trim();
        if (text.isEmpty()) {
            return names;
        }
        for (String part : text.split("[,，;；、]")) {
            String name = part.trim();
            if (!name.isEmpty() && !names.contains(name)) {
                names.add(name);
            }
        }
        return names;
    }

    private String joinNames(List<String> names) {
        StringBuilder builder = new StringBuilder();
        for (String name : names) {
            if (builder.length() > 0) {
                builder.append(",");
            }
            builder.append(name);
        }
        return builder.toString();
    }

    private String firstValue(ApproverRule rule) {
        if (rule == null || rule.getValues() == null || rule.getValues().isEmpty()) {
            return null;
        }
        String value = rule.getValues().get(0);
        return value == null || value.trim().isEmpty() ? null : value.trim();
    }

    private String nameOf(UserRef ref) {
        return ref == null || ref.getRealName() == null ? "" : ref.getRealName();
    }

    private Long parseLong(String value) {
        if (value == null || value.trim().isEmpty()) {
            return null;
        }
        try {
            return Long.valueOf(value.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private BizException notChosen(String nodeCode, List<Long> candidateIds) {
        String detail = "发起时未选择审批人（SELF_SELECT 节点需在发起请求的 approverSelections." + nodeCode + " 中指定";
        detail = candidateIds.isEmpty() ? detail + "，候选范围为全部启用用户）"
                : detail + "，候选范围 " + candidateIds + "）";
        return new BizException(ResultCode.SELF_SELECT_NOT_CHOSEN.getCode(),
                "审批人为空：节点 " + nodeCode + " " + detail);
    }

    private BizException empty(String nodeCode, String detail) {
        return new BizException(ResultCode.APPROVER_EMPTY.getCode(),
                "审批人为空：节点 " + nodeCode + " " + detail);
    }
}
