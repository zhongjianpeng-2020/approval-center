package com.ac.flow.draft.dto;

import lombok.Data;

import java.io.Serializable;
import java.util.Map;

/** 保存草稿请求：id 有则更新、无则新建；flowCode 必填且必须为已发布流程；formData 为对象。 */
@Data
public class DraftSaveReq implements Serializable {

    private static final long serialVersionUID = 1L;

    /** 草稿 id（字符串或数字均可，Jackson 统一下发为字符串）；为空则新建。 */
    private Long id;

    private String flowCode;

    private String title;

    private Map<String, Object> formData;
}
