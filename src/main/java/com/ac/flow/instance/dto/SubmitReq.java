package com.ac.flow.instance.dto;

import lombok.Data;

import java.io.Serializable;
import java.util.List;
import java.util.Map;

/** 发起审批请求（PLAN 3.3 第 27 号 / 3.4）。 */
@Data
public class SubmitReq implements Serializable {

    private static final long serialVersionUID = 1L;

    private String flowCode;

    private String title;

    private Map<String, Object> formData;

    /**
     * SELF_SELECT 节点的发起人选择：{"<nodeCode>": ["<userId>", ...]}。
     * 可选；缺省时该节点解析抛 61010（发起时未选择审批人）。
     * 选择随实例快照落库（flow_instance.approver_selections_json），退回重建同节点任务时可复用。
     */
    private Map<String, List<String>> approverSelections;

    /**
     * 发起时手动追加的抄送人（需求 4.7「发起人可在提交时手动追加抄送人」）：["<userId>", ...]，可选，最多 20 个。
     * 语义：实例创建成功后立即为这些人各写一条 flow_cc（nodeCode 固定 initiator_cc，nodeName 发起人抄送），
     *  不产生任何审批任务、不阻塞流程；抄送人因此成为实例参与人（详情可见、/cc/my 可见）。
     * 校验：每个 id 必须指向启用且未删除的用户，否则 40001 并指明是哪个 id；空数组或不传 = 不加抄送；
     *  允许包含发起人本人（抄送不是审批，不存在自审问题）。
     */
    private List<String> ccUsers;

    /**
     * 草稿 id（P1 FR-APV-03，可选；字符串或数字均可，Jackson 统一转为字符串）：
     * 实例创建成功后，若该草稿属于当前用户则在同一事务内逻辑删除；不属于自己/不存在时忽略，不阻断提交。
     */
    private String draftId;
}
