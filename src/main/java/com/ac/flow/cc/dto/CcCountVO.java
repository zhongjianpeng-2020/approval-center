package com.ac.flow.cc.dto;

import lombok.Data;

import java.io.Serializable;

/** GET /api/v1/cc/count 的 data：{unreadCount}。 */
@Data
public class CcCountVO implements Serializable {

    private static final long serialVersionUID = 1L;

    private Long unreadCount;

    public CcCountVO() {
    }

    public CcCountVO(Long unreadCount) {
        this.unreadCount = unreadCount;
    }
}
