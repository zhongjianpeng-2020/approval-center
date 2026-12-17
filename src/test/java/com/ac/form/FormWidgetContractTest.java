package com.ac.form;

import com.ac.common.web.BizException;
import com.ac.form.service.FormSchemaValidator;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * 契约测试：表单设计器（static/js/views/form.js）可选的每一种 widget，
 * 后端 FormSchemaValidator 都必须接受——否则用户在前端能选、保存却报 40001。
 * 这是 2026-12-14 用户走查缺陷（attachment 被拒）的回归防线。
 */
public class FormWidgetContractTest {

    /** 与前端 form.js 的 WIDGETS 逐字一致，新增控件时必须同步两边。 */
    private static final List<String> DESIGNER_WIDGETS = Arrays.asList(
            "text", "textarea", "number", "amount", "date", "datetime",
            "select", "radio", "checkbox", "dept", "user", "attachment");

    private static String schemaOf(String widget) {
        return String.format("{\"version\":1,\"cols\":2,\"fields\":[{\"fieldKey\":\"f_%s\","
                + "\"label\":\"字段\",\"widget\":\"%s\",\"required\":true}]}", widget, widget);
    }

    @Test
    public void designerWidgetsMustAllBeAccepted() {
        for (String widget : DESIGNER_WIDGETS) {
            assertTrue(FormSchemaValidator.widgets().contains(widget),
                    "后端不接受设计器提供的控件：" + widget);
            try {
                FormSchemaValidator.requireFields(schemaOf(widget));
            } catch (RuntimeException e) {
                fail("控件 " + widget + " 的结构校验失败：" + e.getMessage());
            }
        }
    }

    @Test
    public void attachmentFieldWithTextValuePassesDataValidation() {
        // V1 无文件上传，附件字段的值是「名称/链接」文本（start.js 的输入框即如此）。
        Map<String, Object> data = new LinkedHashMap<String, Object>();
        data.put("f_attachment", "合同扫描件.pdf, http://example.com/a.pdf");
        FormSchemaValidator.validateData(schemaOf("attachment"), data);
    }

    @Test
    public void attachmentFieldMissingStillReportsRequired() {
        Map<String, Object> data = new LinkedHashMap<String, Object>();
        try {
            FormSchemaValidator.validateData(schemaOf("attachment"), data);
            fail("必填附件缺失时应抛出 40001");
        } catch (RuntimeException e) {
            assertTrue(e.getMessage().contains("字段不能为空"),
                    "实际提示：" + e.getMessage());
        }
    }

    // ==================== V1.2：附件值改为真实文件数组后新增的契约 ====================

    private static Map<String, Object> attachmentItem(String fileId, String fileName) {
        Map<String, Object> item = new LinkedHashMap<String, Object>();
        if (fileId != null) {
            item.put("fileId", fileId);
        }
        if (fileName != null) {
            item.put("fileName", fileName);
        }
        return item;
    }

    private static Map<String, Object> attachmentData(Object value) {
        Map<String, Object> data = new LinkedHashMap<String, Object>();
        data.put("f_attachment", value);
        return data;
    }

    private static void assertInvalidAttachment(Map<String, Object> data, String expectedFragment) {
        try {
            FormSchemaValidator.validateData(schemaOf("attachment"), data);
            fail("应抛出 40001：" + data);
        } catch (BizException e) {
            assertEquals(40001, e.getCode(), "错误码必须是 40001");
            assertTrue(e.getMessage().contains(expectedFragment), "实际提示：" + e.getMessage());
        }
    }

    /** 新契约：attachment 的值是数组 [{fileId, fileName}]，正常通过。 */
    @Test
    public void attachmentArrayValuePasses() {
        FormSchemaValidator.validateData(schemaOf("attachment"),
                attachmentData(Arrays.asList(attachmentItem("2132001", "合同.pdf"),
                        attachmentItem("2132002", "附件2.docx"))));
    }

    /** required + 空数组 = 空，必须 40001（数组空判空，不是按 JSON 串长度）。 */
    @Test
    public void attachmentEmptyArrayWithRequiredIsRejected() {
        assertInvalidAttachment(attachmentData(new ArrayList<Object>()), "不能为空");
    }

    /** 数组项缺 fileId → 40001，提示必须点名位置。 */
    @Test
    public void attachmentItemMissingFileIdIsRejected() {
        assertInvalidAttachment(attachmentData(Arrays.asList(attachmentItem(null, "合同.pdf"))), "缺少 fileId");
    }

    /** 数组项缺 fileName → 40001。 */
    @Test
    public void attachmentItemMissingFileNameIsRejected() {
        assertInvalidAttachment(attachmentData(Arrays.asList(attachmentItem("2132001", null))), "缺少 fileName");
    }

    /** 数组长度上限 10，第 11 项 → 40001。 */
    @Test
    public void attachmentArrayOverTenIsRejected() {
        List<Object> items = new ArrayList<Object>();
        for (int i = 0; i < 11; i++) {
            items.add(attachmentItem("213200" + i, "附件" + i + ".pdf"));
        }
        assertInvalidAttachment(attachmentData(items), "最多只能上传 10 个附件");
    }

    /** 兼容旧数据：值仍是历史文本串时按老逻辑只做 maxLength，不能因为改契约就报错。 */
    @Test
    public void legacyStringAttachmentValueStillPasses() {
        FormSchemaValidator.validateData(schemaOf("attachment"),
                attachmentData("合同扫描件.pdf, http://example.com/a.pdf"));
        FormSchemaValidator.validateData(schemaOf("attachment"), attachmentData("单文件.pdf"));
    }

    /** 不能误伤其他控件：number / date / text 行为不变。 */
    @Test
    public void otherWidgetsAreUnaffected() {
        Map<String, Object> numberData = new LinkedHashMap<String, Object>();
        numberData.put("f_number", "12.5");
        FormSchemaValidator.validateData(schemaOf("number"), numberData);

        Map<String, Object> dateData = new LinkedHashMap<String, Object>();
        dateData.put("f_date", "2026-12-15");
        FormSchemaValidator.validateData(schemaOf("date"), dateData);

        Map<String, Object> textData = new LinkedHashMap<String, Object>();
        textData.put("f_text", "普通文本");
        FormSchemaValidator.validateData(schemaOf("text"), textData);
    }
}
