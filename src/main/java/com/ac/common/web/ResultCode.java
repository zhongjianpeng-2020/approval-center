package com.ac.common.web;

/**
 * 统一错误码（PLAN 2.6 / 3.2，前后端逐字一致）。
 */
public enum ResultCode {

    SUCCESS(0, "success"),

    PARAM_INVALID(40001, "参数校验失败"),
    UNAUTHORIZED(40100, "未登录或令牌失效"),
    LOGIN_FAILED(40101, "账号或口令错误"),
    ACCOUNT_DISABLED(40102, "账号已停用"),
    FORBIDDEN(40300, "无权限"),
    NOT_FOUND(40400, "资源不存在"),
    CONFLICT(40900, "数据冲突或重复提交"),
    TOO_MANY_REQUESTS(42900, "请求过于频繁"),
    INTERNAL_ERROR(50000, "系统内部错误"),

    FLOW_NOT_PUBLISHED(61001, "流程未发布或已停用"),
    FLOW_STATUS_ILLEGAL(61002, "流程状态不允许操作"),
    NOT_ASSIGNEE(61003, "非当前处理人"),
    TASK_HANDLED(61004, "任务已处理"),
    RETURN_TARGET_ILLEGAL(61005, "退回目标非法"),
    APPROVER_EMPTY(61006, "审批人为空"),
    NEXT_NODE_FAILED(61007, "下一节点解析失败"),
    FLOW_DEF_ILLEGAL(61008, "流程定义非法"),
    /**
     * 加签形态不受支持（BEFORE 已实现，本码保留给其它未支持场景）。
     * 收到不支持的 signType 时拒绝，绝不假装已支持。
     */
    ADD_SIGN_BEFORE_UNSUPPORTED(61009, "加签形态暂未支持"),
    /**
     * SELF_SELECT 节点发起时未选择审批人。
     * 说明：61007 已被 NEXT_NODE_FAILED（下一节点解析失败）占用，同一个码不能承载两种语义，
     * 否则前端按码映射文案会产生歧义；因此这里用新增的 61010。
     */
    SELF_SELECT_NOT_CHOSEN(61010, "发起时未选择审批人");

    private final int code;
    private final String msg;

    ResultCode(int code, String msg) {
        this.code = code;
        this.msg = msg;
    }

    public int getCode() {
        return code;
    }

    public String getMsg() {
        return msg;
    }
}
