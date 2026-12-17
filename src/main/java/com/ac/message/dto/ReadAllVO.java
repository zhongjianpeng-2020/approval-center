package com.ac.message.dto;

import lombok.Data;

import java.io.Serializable;

/** POST /api/v1/messages/read-all 的 data：{updated}。 */
@Data
public class ReadAllVO implements Serializable {

    private static final long serialVersionUID = 1L;

    private Integer updated;

    public ReadAllVO() {
    }

    public ReadAllVO(Integer updated) {
        this.updated = updated;
    }
}
