package com.ac.file.dto;

import lombok.Data;

import java.io.Serializable;

/**
 * 上传响应（契约逐字）：data: {id(字符串), fileName(原始文件名), size(字节数), contentType}。
 * id 必须是字符串，避免前端 JS 大整数精度丢失。
 */
@Data
public class FileUploadVO implements Serializable {

    private static final long serialVersionUID = 1L;

    private String id;

    /** 原始文件名（不是 uuid 落盘名）。 */
    private String fileName;

    /** 字节数。 */
    private Long size;

    private String contentType;

    public FileUploadVO() {
    }

    public FileUploadVO(String id, String fileName, Long size, String contentType) {
        this.id = id;
        this.fileName = fileName;
        this.size = size;
        this.contentType = contentType;
    }
}
