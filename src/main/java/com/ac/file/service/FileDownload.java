package com.ac.file.service;

import com.ac.file.entity.SysFile;

import java.nio.file.Path;

/**
 * 下载用的文件句柄：实体记录 + 解析后的绝对/相对物理路径。
 * 由 FileService#download 返回，Controller 用它拼响应头并以二进制流输出。
 */
public class FileDownload {

    private final SysFile file;

    private final Path path;

    public FileDownload(SysFile file, Path path) {
        this.file = file;
        this.path = path;
    }

    public SysFile getFile() {
        return file;
    }

    public Path getPath() {
        return path;
    }
}
