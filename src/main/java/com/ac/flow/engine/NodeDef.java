package com.ac.flow.engine;

import lombok.Data;

import java.io.Serializable;

/** 节点定义（PLAN 5.2）：start / approval / cc / condition / end。 */
@Data
public class NodeDef implements Serializable {

    private static final long serialVersionUID = 1L;

    private String nodeCode;

    private String nodeType;

    private String nodeName;

    private ApproverRule approverRule;

    /** ANY 或签 / ALL 会签。 */
    private String signMode;

    private Boolean allowReturn;

    private Integer dueHours;

    /* ---------------- 回调节点（nodeType=callback）配置 ---------------- */

    /** 回调地址，必填，http:// 或 https:// 开头。 */
    private String callbackUrl;

    /** POST（默认）或 GET。 */
    private String callbackMethod;

    /** 请求头 JSON 对象字符串，例如 {"X-Token":"abc"}；值必须为字符串。 */
    private String callbackHeaders;

    /** POST 请求体模板，支持 ${...} 占位符；GET 时忽略。 */
    private String callbackBody;

    /** 请求超时秒数，1-30，默认 5。 */
    private Integer callbackTimeoutSeconds;
}
