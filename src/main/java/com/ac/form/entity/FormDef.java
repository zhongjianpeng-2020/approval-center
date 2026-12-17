package com.ac.form.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.Version;
import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 表单定义（form_def，PLAN 2.3）。
 * version_no 是业务版本（发布 +1），version_no_row 才是乐观锁列，二者禁止混用。
 */
@Data
@TableName("form_def")
public class FormDef implements Serializable {

    private static final long serialVersionUID = 1L;

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;

    private String formCode;

    private String formName;

    /** 业务版本号，发布时 +1。 */
    private Integer versionNo;

    /** 0 草稿 1 已发布 2 已停用。 */
    private Integer status;

    private String schemaJson;

    private String remark;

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

    /** 乐观锁列（对应 version_no_row）。 */
    @Version
    private Integer versionNoRow;
}
