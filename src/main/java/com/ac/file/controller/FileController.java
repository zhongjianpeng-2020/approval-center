package com.ac.file.controller;

import com.ac.common.web.Result;
import com.ac.file.dto.FileMetaVO;
import com.ac.file.dto.FileUploadVO;
import com.ac.file.entity.SysFile;
import com.ac.file.service.FileDownload;
import com.ac.file.service.FileService;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;
import java.nio.file.Files;

/**
 * 附件接口（契约逐字，前端并行实现，字段名不得改）：
 * 1) POST /api/v1/files/upload  multipart/form-data 字段名 file，登录即可（无 @RequirePerm）；
 * 2) GET  /api/v1/files/{id}         二进制流，Content-Disposition: attachment; filename*=UTF-8''...
 * 3) GET  /api/v1/files/{id}/meta    元信息 {id, fileName, size, contentType, uploaderName, createdTime}；
 * 4) DELETE /api/v1/files/{id}       仅上传者本人或 admin。
 *
 * <p>错误一律走 GlobalExceptionHandler 的统一 JSON（HTTP 200 + body.code）：40001 参数/类型不合法、
 * 40400 记录不存在或已删除、40300 无权删除。前端按 body.code 分流，与全站约定一致。</p>
 */
@RestController
@RequestMapping("/api/v1/files")
public class FileController {

    private final FileService fileService;

    public FileController(FileService fileService) {
        this.fileService = fileService;
    }

    @PostMapping("/upload")
    public Result<FileUploadVO> upload(@RequestParam("file") MultipartFile file) {
        return Result.ok(fileService.upload(file));
    }

    @GetMapping("/{id}")
    public ResponseEntity<Resource> download(@PathVariable("id") Long id) throws IOException {
        FileDownload download = fileService.download(id);
        SysFile file = download.getFile();
        Resource resource = new FileSystemResource(download.getPath());
        HttpHeaders headers = new HttpHeaders();
        headers.set(HttpHeaders.CONTENT_TYPE, file.getContentType());
        headers.set(HttpHeaders.CONTENT_DISPOSITION,
                "attachment; filename*=UTF-8''" + encodeFileName(file.getOriginalName()));
        headers.setContentLength(Files.size(download.getPath()));
        return new ResponseEntity<Resource>(resource, headers, HttpStatus.OK);
    }

    @GetMapping("/{id}/meta")
    public Result<FileMetaVO> meta(@PathVariable("id") Long id) {
        return Result.ok(fileService.meta(id));
    }

    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable("id") Long id) {
        fileService.delete(id);
        return Result.ok();
    }

    /** RFC 5987 的 filename*：UTF-8 百分号编码，空格用 %20（URLEncoder 默认的 + 不能用于 URL 路径/头）。 */
    private String encodeFileName(String name) {
        String value = name == null ? "download" : name;
        try {
            return URLEncoder.encode(value, "UTF-8").replace("+", "%20");
        } catch (UnsupportedEncodingException e) {
            return "download";
        }
    }
}
