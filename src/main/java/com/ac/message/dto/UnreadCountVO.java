package com.ac.message.dto;

import lombok.Data;

import java.io.Serializable;

/** GET /api/v1/messages/count 的 data：{unreadCount}。 */
@Data
public class UnreadCountVO implements Serializable {

    private static final long serialVersionUID = 1L;

    private Long unreadCount;

    public UnreadCountVO() {
    }

    public UnreadCountVO(Long unreadCount) {
        this.unreadCount = unreadCount;
    }
}
