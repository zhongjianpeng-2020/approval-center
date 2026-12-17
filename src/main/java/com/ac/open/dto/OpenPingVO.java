package com.ac.open.dto;

import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;

/** 探活响应：签名校验通过后返回 {appKey, serverTime}，第三方可据此校正自己的时间戳。 */
@Data
public class OpenPingVO implements Serializable {

    private static final long serialVersionUID = 1L;

    private String appKey;

    private LocalDateTime serverTime;

    public OpenPingVO() {
    }

    public OpenPingVO(String appKey, LocalDateTime serverTime) {
        this.appKey = appKey;
        this.serverTime = serverTime;
    }
}
