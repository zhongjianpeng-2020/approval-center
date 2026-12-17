package com.ac.file.service;

import com.ac.file.dto.FileMetaVO;
import com.ac.file.dto.FileUploadVO;
import org.springframework.web.multipart.MultipartFile;

/**
 * 附件服务：上传（落本地磁盘 + 记录 sys_file）、下载、元信息、删除。
 */
public interface FileService {

    /** 上传单文件：校验大小/扩展名/文件头魔数后落盘并入库，返回 id(字符串)。 */
    FileUploadVO upload(MultipartFile file);

    /** 按 id 取下载句柄；记录不存在或已逻辑删除 → 40400。 */
    FileDownload download(Long id);

    /** 元信息；记录不存在或已逻辑删除 → 40400。 */
    FileMetaVO meta(Long id);

    /** 删除：仅上传者本人或 admin（perms 含 "*"）可删；逻辑删除记录并清理物理文件。 */
    void delete(Long id);
}
