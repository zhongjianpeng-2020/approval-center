package com.ac.open.dto;

import lombok.Data;

import java.io.Serializable;
import java.util.Map;

/** 第三方发起审批请求：body {flowCode, title, formData, idempotencyKey, initiatorId, initiatorUsername}。 */
@Data
public class OpenInstanceCreateReq implements Serializable {

    private static final long serialVersionUID = 1L;

    private String flowCode;

    private String title;

    private Map<String, Object> formData;

    /** 幂等键：同一 app 同一 key 重复提交返回首次结果。 */
    private String idempotencyKey;

    /**
     * 发起人用户ID（可选，纯数字，如 "1004"）。非空时优先于 initiatorUsername；
     * 两个都为空时沿用应用默认发起人（sys_config open.app.&lt;appKey&gt;.user-id / admin）。
     */
    private String initiatorId;

    /** 发起人登录账号（可选，如 "wang.fang"）。仅在 initiatorId 为空时生效。 */
    private String initiatorUsername;
}
