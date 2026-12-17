package com.ac.file.entity;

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
 * 附件文件表 sys_file（V1.2 新增）。
 *
 * <p>file_name 是落盘名（uuid.ext），original_name 是用户上传时的原始名（可能是中文）；
 * storage_path 是相对存储根目录的路径（如 202612/uuid.png），DB 里不存绝对路径，
 * 便于整库迁移或多实例共享宿主机目录。</p>
 */
@Data
@TableName("sys_file")
public class SysFile implements Serializable {

    private static final long serialVersionUID = 1L;

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;

    /** 存储文件名：uuid.扩展名。 */
    private String fileName;

    /** 原始文件名：用户上传时的名字，含中文也原样保存。 */
    private String originalName;

    /** MIME 类型。 */
    private String contentType;

    /** 字节数。 */
    private Long fileSize;

    /** 相对存储根目录的路径，如 202612/uuid.png。 */
    private String storagePath;

    /** 内容 MD5（32 位小写 hex）。 */
    private String md5;

    /** 上传人用户ID。 */
    private Long uploaderId;

    /** 上传人姓名（冗余，详情接口免连表）。 */
    private String uploaderName;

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
