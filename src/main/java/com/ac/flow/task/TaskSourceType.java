package com.ac.flow.task;

/**
 * 任务来源类型（flow_task.source_type，TINYINT，库表默认 0）。V1 三种取值：
 * <ul>
 *   <li>NORMAL=0：引擎按审批人规则正常生成的任务（含退回重建）；</li>
 *   <li>TRANSFER=1：转办产生的新任务（source_task_id 指向被转办的原任务）；</li>
 *   <li>ADD_SIGN=2：后加签产生的任务（与主任务同一 instance_id + node_code）。</li>
 * </ul>
 * 对外 JSON 统一用字符串标签 NORMAL / TRANSFER / ADD_SIGN（详情页 currentTasks[].sourceType）。
 */
public final class TaskSourceType {

    /** 正常任务。 */
    public static final int NORMAL = 0;

    /** 转办任务。 */
    public static final int TRANSFER = 1;

    /** 后加签任务。 */
    public static final int ADD_SIGN = 2;

    /**
     * 委托任务（V1 新增）：原处理人当前有生效中委托时，任务直接派给受托人，
     * 原处理人记录在 flow_task.original_assignee_id / original_assignee_name。
     */
    public static final int DELEGATE = 3;

    private TaskSourceType() {
    }

    /** 库内数值 → 对外标签；未知值按 NORMAL 兜底展示，避免详情页出现 null。 */
    public static String labelOf(Integer sourceType) {
        if (sourceType == null || sourceType.intValue() == NORMAL) {
            return "NORMAL";
        }
        if (sourceType.intValue() == TRANSFER) {
            return "TRANSFER";
        }
        if (sourceType.intValue() == ADD_SIGN) {
            return "ADD_SIGN";
        }
        if (sourceType.intValue() == DELEGATE) {
            return "DELEGATE";
        }
        return "NORMAL";
    }
}