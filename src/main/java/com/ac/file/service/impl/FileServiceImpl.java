package com.ac.file.service.impl;

import com.ac.common.security.CurrentUser;
import com.ac.common.security.UserContext;
import com.ac.common.web.BizException;
import com.ac.common.web.ResultCode;
import com.ac.file.dto.FileMetaVO;
import com.ac.file.dto.FileUploadVO;
import com.ac.file.entity.SysFile;
import com.ac.file.mapper.SysFileMapper;
import com.ac.file.service.FileDownload;
import com.ac.file.service.FileService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/**
 * 附件服务实现（V1.2）：文件落本机磁盘，路径 ./data/uploads/yyyyMM/uuid.ext（自动建目录）。
 *
 * <p>安全约束：</p>
 * 1) 单文件 ≤ 20MB；扩展名白名单 pdf/jpg/jpeg/png/gif/doc/docx/xls/xlsx/ppt/pptx/txt/zip；
 * 2) 同时校验文件头魔数，挡住把 .exe 改名成 .pdf 这类伪装（MZ/ELF 头直接拒绝）；
 * 3) 原始文件名只做展示与 Content-Disposition，落盘名一律 uuid + 白名单扩展名，杜绝路径穿越；
 * 4) 记录里的 storage_path 是相对路径，下载时再拼 storage-root，并校验不越界。
 */
@Service
public class FileServiceImpl implements FileService {

    private static final Logger log = LoggerFactory.getLogger(FileServiceImpl.class);

    /** 单文件上限 20MB（业务限制，与容器 25MB 的兜底分开）。 */
    public static final long MAX_FILE_SIZE = 20L * 1024L * 1024L;

    private static final Set<String> ALLOWED_EXTENSIONS = new HashSet<String>(Arrays.asList(
            "pdf", "jpg", "jpeg", "png", "gif", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "zip"));

    private static final byte[] MAGIC_PDF = ascii("%PDF");
    private static final byte[] MAGIC_PNG = new byte[]{
            (byte) 0x89, (byte) 0x50, (byte) 0x4E, (byte) 0x47, (byte) 0x0D, (byte) 0x0A, (byte) 0x1A, (byte) 0x0A};
    private static final byte[] MAGIC_JPG = new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF};
    private static final byte[] MAGIC_GIF87 = ascii("GIF87a");
    private static final byte[] MAGIC_GIF89 = ascii("GIF89a");
    /** OLE2 复合文档（doc/xls/ppt 老格式）。 */
    private static final byte[] MAGIC_OLE2 = new byte[]{
            (byte) 0xD0, (byte) 0xCF, (byte) 0x11, (byte) 0xE0, (byte) 0xA1, (byte) 0xB1, (byte) 0x1A, (byte) 0xE1};

    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("yyyyMM");

    private final SysFileMapper sysFileMapper;

    private final Path storageRoot;

    public FileServiceImpl(SysFileMapper sysFileMapper,
                           @Value("${app.file.storage-root:./data/uploads}") String storageRoot) {
        this.sysFileMapper = sysFileMapper;
        this.storageRoot = Paths.get(storageRoot).normalize();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public FileUploadVO upload(MultipartFile file) {
        if (file == null || file.isEmpty() || file.getSize() <= 0L) {
            throw invalid("文件不能为空");
        }
        long size = file.getSize();
        if (size > MAX_FILE_SIZE) {
            throw invalid("文件大小不能超过 20MB（当前 " + size + " 字节）");
        }
        String originalName = sanitizeOriginalName(file.getOriginalFilename());
        String ext = extensionOf(originalName);
        if (ext.isEmpty() || !ALLOWED_EXTENSIONS.contains(ext)) {
            throw invalid("文件类型不允许：" + originalName + "，仅支持 "
                    + String.join("/", ALLOWED_EXTENSIONS) + " 格式");
        }
        try {
            checkMagic(file, ext, originalName);
        } catch (IOException e) {
            throw new BizException(ResultCode.INTERNAL_ERROR.getCode(), "附件读取失败，请重试");
        }

        CurrentUser user = requireUser();
        String month = LocalDateTime.now().format(MONTH);
        String storedName = UUID.randomUUID().toString().replace("-", "") + "." + ext;
        String relativePath = month + "/" + storedName;
        Path targetDirectory = storageRoot.resolve(month);
        Path target = targetDirectory.resolve(storedName);
        String md5;
        try {
            Files.createDirectories(targetDirectory);
            md5 = writeAndDigest(file, target);
        } catch (IOException e) {
            log.error("[file] 落盘失败 path={}", target, e);
            throw new BizException(ResultCode.INTERNAL_ERROR.getCode(), "附件保存失败，请重试");
        }

        SysFile entity = new SysFile();
        entity.setFileName(storedName);
        entity.setOriginalName(originalName);
        entity.setContentType(resolveContentType(file.getContentType(), ext));
        entity.setFileSize(Long.valueOf(size));
        entity.setStoragePath(relativePath);
        entity.setMd5(md5);
        entity.setUploaderId(user.getId());
        entity.setUploaderName(uploaderName(user));
        try {
            sysFileMapper.insert(entity);
        } catch (RuntimeException e) {
            // 入库失败要把已经落盘的文件清掉，避免磁盘垃圾
            deleteQuietly(target);
            throw e;
        }
        log.info("[file] 上传成功 id={} name={} size={} path={}", entity.getId(), originalName, size, relativePath);
        return new FileUploadVO(String.valueOf(entity.getId()), originalName, Long.valueOf(size), entity.getContentType());
    }

    @Override
    public FileDownload download(Long id) {
        SysFile entity = require(id);
        Path path = resolvePath(entity);
        if (!Files.isRegularFile(path)) {
            // 记录在但物理文件丢了：对前端同样是「资源不存在」
            throw new BizException(ResultCode.NOT_FOUND.getCode(), "附件文件不存在或已被清理");
        }
        return new FileDownload(entity, path);
    }

    @Override
    public FileMetaVO meta(Long id) {
        SysFile entity = require(id);
        FileMetaVO vo = new FileMetaVO();
        vo.setId(String.valueOf(entity.getId()));
        vo.setFileName(entity.getOriginalName());
        vo.setSize(entity.getFileSize());
        vo.setContentType(entity.getContentType());
        vo.setUploaderName(entity.getUploaderName());
        vo.setCreatedTime(entity.getCreatedTime());
        return vo;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void delete(Long id) {
        SysFile entity = require(id);
        CurrentUser user = requireUser();
        boolean admin = user.getPerms() != null && user.getPerms().contains("*");
        boolean owner = entity.getUploaderId() != null && entity.getUploaderId().equals(user.getId());
        if (!admin && !owner) {
            throw new BizException(ResultCode.FORBIDDEN.getCode(), "无权删除该附件：仅上传者本人或管理员可删");
        }
        sysFileMapper.deleteById(id);
        deleteQuietly(resolvePath(entity));
        log.info("[file] 删除成功 id={} name={} by={}", id, entity.getOriginalName(), user.getId());
    }

    // ==================== 内部实现 ====================

    private SysFile require(Long id) {
        SysFile entity = id == null ? null : sysFileMapper.selectById(id);
        if (entity == null) {
            throw new BizException(ResultCode.NOT_FOUND.getCode(), "附件不存在或已删除");
        }
        return entity;
    }

    private CurrentUser requireUser() {
        CurrentUser user = UserContext.get();
        if (user == null || user.getId() == null) {
            throw new BizException(ResultCode.UNAUTHORIZED);
        }
        return user;
    }

    private String uploaderName(CurrentUser user) {
        String realName = user.getRealName();
        if (realName != null && !realName.trim().isEmpty()) {
            return truncate(realName.trim(), 50);
        }
        String username = user.getUsername();
        return username == null || username.isEmpty() ? "未知用户" : truncate(username, 50);
    }

    private Path resolvePath(SysFile entity) {
        String relative = entity.getStoragePath();
        if (relative == null || relative.trim().isEmpty()) {
            throw new BizException(ResultCode.NOT_FOUND.getCode(), "附件不存在或已删除");
        }
        Path path = storageRoot.resolve(relative.replace('\\', '/')).normalize();
        if (!path.startsWith(storageRoot)) {
            // 数据库被篡改成 ../ 时也拒绝，防止越界读取
            throw new BizException(ResultCode.NOT_FOUND.getCode(), "附件路径非法");
        }
        return path;
    }

    /** 原始文件名：去掉 Windows/浏览器带的目录前缀、控制字符与引号，最长 255。 */
    private String sanitizeOriginalName(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            throw invalid("文件名不能为空");
        }
        String name = raw.trim();
        int slash = name.lastIndexOf('/');
        int backslash = name.lastIndexOf('\\');
        int cut = Math.max(slash, backslash);
        if (cut >= 0) {
            name = name.substring(cut + 1);
        }
        StringBuilder builder = new StringBuilder(name.length());
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (c < 0x20 || c == 0x7F || c == '"' || c == '\r' || c == '\n') {
                continue;
            }
            builder.append(c);
        }
        String cleaned = builder.toString().trim();
        if (cleaned.isEmpty()) {
            throw invalid("文件名不能为空");
        }
        return truncate(cleaned, 255);
    }

    private String extensionOf(String name) {
        int dot = name.lastIndexOf('.');
        if (dot < 0 || dot == name.length() - 1) {
            return "";
        }
        return name.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    private void checkMagic(MultipartFile file, String ext, String originalName) throws IOException {
        byte[] head = readHead(file, 8);
        boolean matched;
        String expected;
        if ("pdf".equals(ext)) {
            matched = startsWith(head, MAGIC_PDF);
            expected = "PDF 文件头（%PDF）";
        } else if ("jpg".equals(ext) || "jpeg".equals(ext)) {
            matched = startsWith(head, MAGIC_JPG);
            expected = "JPEG 文件头（FF D8 FF）";
        } else if ("png".equals(ext)) {
            matched = startsWith(head, MAGIC_PNG);
            expected = "PNG 文件头（89 50 4E 47）";
        } else if ("gif".equals(ext)) {
            matched = startsWith(head, MAGIC_GIF87) || startsWith(head, MAGIC_GIF89);
            expected = "GIF 文件头（GIF87a/GIF89a）";
        } else if ("zip".equals(ext)) {
            matched = isZip(head);
            expected = "ZIP 文件头（PK\\x03\\x04）";
        } else if ("docx".equals(ext) || "xlsx".equals(ext) || "pptx".equals(ext)) {
            matched = isZip(head);
            expected = "Office OpenXML（ZIP）文件头（PK\\x03\\x04）";
        } else if ("doc".equals(ext) || "xls".equals(ext) || "ppt".equals(ext)) {
            // 老格式是 OLE2；也容忍用户把 docx 直接改名成 doc，避免误杀
            matched = startsWith(head, MAGIC_OLE2) || isZip(head);
            expected = "OLE2（D0 CF 11 E0）或 Office OpenXML（ZIP）文件头";
        } else if ("txt".equals(ext)) {
            matched = isPlainText(head);
            expected = "纯文本内容（不含 NUL 字节）";
        } else {
            matched = false;
            expected = "受支持的文件头";
        }
        if (!matched) {
            throw invalid("文件内容与扩展名不符：文件 " + originalName + " 后缀为 ." + ext
                    + "，但文件头不是 " + expected + "，可能被改名或已损坏");
        }
    }

    private byte[] readHead(MultipartFile file, int count) throws IOException {
        byte[] buffer = new byte[count];
        int read = 0;
        try (InputStream in = file.getInputStream()) {
            while (read < count) {
                int n = in.read(buffer, read, count - read);
                if (n <= 0) {
                    break;
                }
                read += n;
            }
        }
        if (read == count) {
            return buffer;
        }
        byte[] head = new byte[read];
        System.arraycopy(buffer, 0, head, 0, read);
        return head;
    }

    private String writeAndDigest(MultipartFile file, Path target) throws IOException {
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("MD5");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("MD5 不可用", e);
        }
        try (InputStream in = file.getInputStream();
             DigestInputStream digestStream = new DigestInputStream(in, digest)) {
            Files.copy(digestStream, target, StandardCopyOption.REPLACE_EXISTING);
        }
        return toHex(digest.digest());
    }

    private String resolveContentType(String declared, String ext) {
        if (declared != null) {
            String value = declared.trim();
            // 浏览器/curl 常常发 application/octet-stream，此时按扩展名给出更准确的类型
            if (!value.isEmpty() && !"application/octet-stream".equalsIgnoreCase(value)) {
                return truncate(value, 128);
            }
        }
        return truncate(guessContentType(ext), 128);
    }

    private String guessContentType(String ext) {
        if ("pdf".equals(ext)) {
            return "application/pdf";
        }
        if ("jpg".equals(ext) || "jpeg".equals(ext)) {
            return "image/jpeg";
        }
        if ("png".equals(ext)) {
            return "image/png";
        }
        if ("gif".equals(ext)) {
            return "image/gif";
        }
        if ("txt".equals(ext)) {
            return "text/plain";
        }
        if ("zip".equals(ext)) {
            return "application/zip";
        }
        if ("doc".equals(ext)) {
            return "application/msword";
        }
        if ("docx".equals(ext)) {
            return "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
        }
        if ("xls".equals(ext)) {
            return "application/vnd.ms-excel";
        }
        if ("xlsx".equals(ext)) {
            return "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
        }
        if ("ppt".equals(ext)) {
            return "application/vnd.ms-powerpoint";
        }
        if ("pptx".equals(ext)) {
            return "application/vnd.openxmlformats-officedocument.presentationml.presentation";
        }
        return "application/octet-stream";
    }

    private void deleteQuietly(Path path) {
        try {
            if (path != null) {
                Files.deleteIfExists(path);
            }
        } catch (IOException e) {
            log.warn("[file] 物理文件清理失败 path={}: {}", path, e.getMessage());
        }
    }

    private static boolean isZip(byte[] head) {
        return head.length >= 4
                && head[0] == 'P' && head[1] == 'K'
                && ((head[2] == 0x03 && head[3] == 0x04)
                || (head[2] == 0x05 && head[3] == 0x06)
                || (head[2] == 0x07 && head[3] == 0x08));
    }

    private static boolean isPlainText(byte[] head) {
        if (head.length == 0) {
            return false;
        }
        for (int i = 0; i < head.length; i++) {
            if (head[i] == 0x00) {
                return false;
            }
        }
        return true;
    }

    private static boolean startsWith(byte[] data, byte[] prefix) {
        if (data.length < prefix.length) {
            return false;
        }
        for (int i = 0; i < prefix.length; i++) {
            if (data[i] != prefix[i]) {
                return false;
            }
        }
        return true;
    }

    private static byte[] ascii(String value) {
        byte[] bytes = new byte[value.length()];
        for (int i = 0; i < value.length(); i++) {
            bytes[i] = (byte) value.charAt(i);
        }
        return bytes;
    }

    private static String toHex(byte[] bytes) {
        StringBuilder builder = new StringBuilder(bytes.length * 2);
        for (int i = 0; i < bytes.length; i++) {
            builder.append(Character.forDigit((bytes[i] >> 4) & 0x0F, 16));
            builder.append(Character.forDigit(bytes[i] & 0x0F, 16));
        }
        return builder.toString();
    }

    private static String truncate(String value, int max) {
        String text = value == null ? "" : value;
        return text.length() <= max ? text : text.substring(0, max);
    }

    private static BizException invalid(String detail) {
        return new BizException(ResultCode.PARAM_INVALID.getCode(), "参数校验失败：" + detail);
    }
}
