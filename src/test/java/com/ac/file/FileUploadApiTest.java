package com.ac.file;

import com.ac.common.security.TokenService;
import com.ac.common.util.JsonUtils;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;

/**
 * 附件上传/下载接口契约测试（V1.2，契约逐字，前端并行实现）。
 *
 * <p>钉住以下语义：</p>
 * 1) POST /api/v1/files/upload（字段名 file）登录即可，成功返回 data:{id(字符串), fileName, size, contentType}；
 * 2) 扩展名白名单 + 文件头魔数双校验：把 .exe 改名成 .pdf 必须 40001（MZ 头）；
 * 3) 单文件 > 20MB 必须 40001；
 * 4) GET /api/v1/files/{id} 返回二进制流，字节数与上传完全一致，
 *    Content-Disposition: attachment; filename*=UTF-8''&lt;urlencoded 原始文件名&gt;（中文名也正确）；
 * 5) GET /api/v1/files/{id}/meta 返回 uploaderName / createdTime；
 * 6) 未登录上传 40100，记录不存在/已删除 40400（JSON 而非二进制）；DELETE 仅上传者本人或 admin。
 *
 * <p>文件落盘根目录用 target/test-uploads，避免污染运行态数据目录。</p>
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:ac_file_test;MODE=MySQL;DATABASE_TO_UPPER=FALSE;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "app.file.storage-root=./target/test-uploads"
})
@AutoConfigureMockMvc
class FileUploadApiTest {

    /** 演示库里的普通员工（王芳，EMPLOYEE）。 */
    private static final long WANG_FANG = 1004L;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private TokenService tokenService;

    @Test
    void uploadPngReturnsFileId() throws Exception {
        byte[] content = pngBytes(2048);
        Map<String, Object> data = upload("logo.png", "image/png", content);
        assertTrue(data.get("id") instanceof String, "id 必须序列化为字符串：" + data);
        assertEquals("logo.png", data.get("fileName"), "fileName 必须是原始文件名");
        assertEquals(2048L, ((Number) data.get("size")).longValue(), "size 必须是字节数");
        assertEquals("image/png", data.get("contentType"));
    }

    @Test
    void uploadExeRenamedAsPdfIsRejected() throws Exception {
        // Windows 可执行文件头 MZ，改名成 .pdf 上传：魔数校验必须挡住
        byte[] exe = new byte[512];
        exe[0] = 'M';
        exe[1] = 'Z';
        for (int i = 2; i < exe.length; i++) {
            exe[i] = (byte) (i % 251);
        }
        Map<String, Object> body = uploadRaw("contract.pdf", "application/pdf", exe);
        assertEquals(40001, code(body), "伪装 pdf 的可执行文件必须被拒：" + body);
        assertTrue(msg(body).contains("文件内容与扩展名不符"), "必须说明拒绝原因：" + msg(body));
    }

    @Test
    void uploadOver20MbIsRejected() throws Exception {
        byte[] huge = pdfBytes(20 * 1024 * 1024 + 1);
        Map<String, Object> body = uploadRaw("big.pdf", "application/pdf", huge);
        assertEquals(40001, code(body), "超过 20MB 必须被拒：" + body);
        assertTrue(msg(body).contains("20MB"), "必须说明大小上限：" + msg(body));
    }

    @Test
    void downloadReturnsBinaryWithOriginalNameHeader() throws Exception {
        byte[] content = pdfBytes(1024);
        Map<String, Object> data = upload("合同.pdf", "application/pdf", content);
        String id = String.valueOf(data.get("id"));

        MockHttpServletResponse response = mockMvc.perform(get("/api/v1/files/" + id)
                .header("Authorization", token(WANG_FANG, "wang.fang"))).andReturn().getResponse();

        assertEquals(200, response.getStatus(), "下载必须 HTTP 200");
        assertArrayEquals(content, response.getContentAsByteArray(), "下载字节数必须与上传完全一致");
        assertEquals(content.length, response.getContentLength(), "Content-Length 必须等于上传大小");
        // 容器（CharacterEncodingFilter force=true）会给响应头补 charset，判定时只比对 MediaType
        assertTrue(String.valueOf(response.getContentType()).startsWith("application/pdf"),
                "Content-Type 必须用记录里的：实际 " + response.getContentType());
        // 合同.pdf 的 UTF-8 百分号编码：%E5%90%88%E5%90%8C.pdf
        assertEquals("attachment; filename*=UTF-8''%E5%90%88%E5%90%8C.pdf",
                response.getHeader("Content-Disposition"), "filename* 必须是 urlencode 后的原始文件名");
    }

    @Test
    void metaReturnsUploaderAndCreatedTime() throws Exception {
        byte[] content = pdfBytes(1024);
        Map<String, Object> data = upload("合同.pdf", "application/pdf", content);
        String id = String.valueOf(data.get("id"));

        MockHttpServletResponse response = mockMvc.perform(get("/api/v1/files/" + id + "/meta")
                .header("Authorization", token(WANG_FANG, "wang.fang"))).andReturn().getResponse();
        Map<String, Object> body = JsonUtils.parseMap(response.getContentAsString());
        assertEquals(0, code(body), "meta 应成功：" + body);
        Map<String, Object> meta = dataOf(body);
        assertEquals(id, String.valueOf(meta.get("id")), "id 必须是字符串");
        assertEquals("合同.pdf", meta.get("fileName"));
        assertEquals(1024L, ((Number) meta.get("size")).longValue());
        assertEquals("application/pdf", meta.get("contentType"));
        assertEquals("王芳", meta.get("uploaderName"), "uploaderName 必须是上传人姓名");
        assertNotNull(meta.get("createdTime"), "createdTime 必须返回");
    }

    @Test
    void uploadWithoutTokenReturns40100() throws Exception {
        MockMultipartFile file = new MockMultipartFile("file", "logo.png", "image/png", pngBytes(64));
        MockHttpServletResponse response = mockMvc.perform(multipart("/api/v1/files/upload").file(file))
                .andReturn().getResponse();
        Map<String, Object> body = JsonUtils.parseMap(response.getContentAsString());
        assertEquals(40100, code(body), "未登录上传必须 40100：" + body);
    }

    @Test
    void missingFileReturns40400Json() throws Exception {
        MockHttpServletResponse response = mockMvc.perform(get("/api/v1/files/999999999")
                .header("Authorization", token(WANG_FANG, "wang.fang"))).andReturn().getResponse();
        Map<String, Object> body = JsonUtils.parseMap(response.getContentAsString());
        assertEquals(40400, code(body), "不存在的附件必须 40400 JSON：" + body);
    }

    @Test
    void ownerCanDeleteAndFileDisappears() throws Exception {
        Map<String, Object> data = upload("待删.pdf", "application/pdf", pdfBytes(256));
        String id = String.valueOf(data.get("id"));
        String token = token(WANG_FANG, "wang.fang");

        MockHttpServletResponse deleted = mockMvc.perform(delete("/api/v1/files/" + id)
                .header("Authorization", token)).andReturn().getResponse();
        assertEquals(0, code(JsonUtils.parseMap(deleted.getContentAsString())), "上传者本人可删");

        MockHttpServletResponse after = mockMvc.perform(get("/api/v1/files/" + id)
                .header("Authorization", token)).andReturn().getResponse();
        assertEquals(40400, code(JsonUtils.parseMap(after.getContentAsString())),
                "逻辑删除后再下载必须 40400：" + after.getContentAsString());
    }

    // ==================== 测试辅助 ====================

    private Map<String, Object> upload(String name, String contentType, byte[] content) throws Exception {
        Map<String, Object> body = uploadRaw(name, contentType, content);
        assertEquals(0, code(body), "上传应成功：" + body);
        return dataOf(body);
    }

    private Map<String, Object> uploadRaw(String name, String contentType, byte[] content) throws Exception {
        MockMultipartFile file = new MockMultipartFile("file", name, contentType, content);
        MockHttpServletResponse response = mockMvc.perform(multipart("/api/v1/files/upload")
                .file(file)
                .header("Authorization", token(WANG_FANG, "wang.fang"))).andReturn().getResponse();
        return JsonUtils.parseMap(response.getContentAsString());
    }

    private String token(long userId, String username) {
        return "Bearer " + tokenService.issue(Long.valueOf(userId), username);
    }

    /** 合法的最小 PNG：8 字节标准文件头 + 填充内容。 */
    private static byte[] pngBytes(int size) {
        byte[] bytes = new byte[size];
        bytes[0] = (byte) 0x89;
        bytes[1] = 0x50;
        bytes[2] = 0x4E;
        bytes[3] = 0x47;
        bytes[4] = 0x0D;
        bytes[5] = 0x0A;
        bytes[6] = 0x1A;
        bytes[7] = 0x0A;
        for (int i = 8; i < size; i++) {
            bytes[i] = (byte) (i % 251);
        }
        return bytes;
    }

    /** 合法的 PDF：%PDF-1.4 文件头 + 填充内容。 */
    private static byte[] pdfBytes(int size) {
        byte[] bytes = new byte[size];
        byte[] head = "%PDF-1.4\n".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        System.arraycopy(head, 0, bytes, 0, head.length);
        for (int i = head.length; i < size; i++) {
            bytes[i] = 'A';
        }
        return bytes;
    }

    private int code(Map<String, Object> body) {
        Object value = body.get("code");
        return value instanceof Number ? ((Number) value).intValue() : -1;
    }

    private String msg(Map<String, Object> body) {
        Object value = body.get("msg");
        return value == null ? "" : String.valueOf(value);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> dataOf(Map<String, Object> body) {
        Object data = body.get("data");
        return data instanceof Map ? (Map<String, Object>) data : new LinkedHashMap<String, Object>();
    }
}
