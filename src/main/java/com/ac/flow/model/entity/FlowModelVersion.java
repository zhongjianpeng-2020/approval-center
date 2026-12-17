package com.ac.flow.model.entity;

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
 * 流程模型版本快照（flow_model_version）。
 * 只增不删：每次发布写入一条，回滚只覆盖 flow_model，不修改/删除快照。
 * 注意：version_no 在本表是业务版本号（唯一键 flow_code + version_no），
 * 不是乐观锁列，因此本表没有 version_no_row。
 */
@Data
@TableName("flow_model_version")
public class FlowModelVersion implements Serializable {

    private static final long serialVersionUID = 1L;

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;

    private String flowCode;

    private Integer versionNo;

    private String flowName;

    private String category;

    private String formCode;

    private String nodeJson;

    private String remark;

    private Long publishedBy;

    private String publishedByName;

    private LocalDateTime publishTime;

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
}
