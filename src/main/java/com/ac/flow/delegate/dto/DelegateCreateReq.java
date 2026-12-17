package com.ac.flow.delegate.dto;

import lombok.Data;

import java.io.Serializable;

/**
 * 新建委托请求：{delegateId, flowScope, startTime, endTime, remark}。
 * 时间用字符串接收（yyyy-MM-dd HH:mm:ss / ISO / yyyy-MM-dd 均可），由服务端宽松解析后落库。
 */
@Data
public class DelegateCreateReq implements Serializable {

    private static final long serialVersionUID = 1L;

    private Long delegateId;

    /** null 或空 = 全部流程；否则逗号分隔 flowCode。 */
    private String flowScope;

    private String startTime;

    private String endTime;

    private String remark;
}
