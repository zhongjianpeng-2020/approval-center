package com.ac.flow.draft.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 审批草稿（flow_draft，P1 FR-APV-03）：保存发起页未提交的表单。
 * 草稿不产生流程实例、不占用单号；提交时由 POST /instances 带 draftId 清理。
 * 按 user_id 归属，只有本人可读写；updated_time 超过 30 天由 DraftCleanupTask 清理。
 */
@Data
@TableName("flow_draft")
public class FlowDraft implements Serializable {

    private static final long serialVersionUID = 1L;

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;

    /** 草稿归属用户（当前登录用户）。 */
    private Long userId;

    private String flowCode;

    private String flowName;

    private String formCode;

    private String title;

    /** 表单数据 JSON 字符串。 */
    private String formData;

    @TableField(fill = FieldFill.INSERT)
    private Long createdBy;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createdTime;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    private Long updatedBy;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updatedTime;

    @TableLogic
    private Integer deleted;

    private Integer versionNo;
}
