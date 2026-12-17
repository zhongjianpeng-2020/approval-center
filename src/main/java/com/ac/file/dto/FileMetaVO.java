package com.ac.file.dto;

import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 附件元信息（契约逐字）：{id, fileName, size, contentType, uploaderName, createdTime}。
 */
@Data
public class FileMetaVO implements Serializable {

    private static final long serialVersionUID = 1L;

    private String id;

    private String fileName;

    private Long size;

    private String contentType;

    private String uploaderName;

    private LocalDateTime createdTime;
}
