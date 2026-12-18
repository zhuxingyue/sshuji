package com.company.sdp.common;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HtmlSanitizerTest {

    @Test
    void removesScriptAndEventHandlers() {
        String dirty = "<p onclick=\"steal()\">说明</p><script>alert(1)</script><img src=\"x\" onerror=\"alert(2)\">";
        String clean = HtmlSanitizer.clean(dirty);
        assertFalse(clean.contains("<script"));
        assertFalse(clean.contains("onclick"));
        assertFalse(clean.contains("onerror"));
        assertTrue(clean.contains("说明"));
    }

    @Test
    void keepsEditorFormatting() {
        String html = "<h2>目标</h2><ul><li><strong>甲方</strong>数据</li></ul>"
                + "<p style=\"text-align: center\">居中</p>";
        String clean = HtmlSanitizer.clean(html);
        assertTrue(clean.contains("<h2>"));
        assertTrue(clean.contains("<strong>"));
        assertTrue(clean.contains("<li>"));
        assertTrue(clean.contains("text-align: center"));
    }

    @Test
    void rejectsJavascriptProtocol() {
        String clean = HtmlSanitizer.clean("<a href=\"javascript:alert(1)\">链接</a>");
        assertFalse(clean.contains("javascript:"));
    }

    @Test
    void keepsInlineAttachmentImages() {
        String html = "<p><img src=\"/api/v1/public/attachments/F2026121440941358/content?sig=abc123\" alt=\"图\"></p>";
        String clean = HtmlSanitizer.clean(html);
        assertTrue(clean.contains("/api/v1/public/attachments/F2026121440941358/content?sig=abc123"));
        assertFalse(clean.contains("inline.sdp.local"));
    }

    @Test
    void removesDataUriAndJavascriptImages() {
        String clean = HtmlSanitizer.clean(
                "<img src=\"data:image/png;base64,AAAA\"><img src=\"javascript:alert(1)\">");
        assertFalse(clean.contains("data:image"));
        assertFalse(clean.contains("javascript"));
    }

    @Test
    void blankInputBecomesNull() {
        assertNull(HtmlSanitizer.clean("   "));
        assertNull(HtmlSanitizer.clean(null));
        String plain = HtmlSanitizer.toPlainText("<h2>目标</h2><p>内容</p>");
        assertTrue(plain.contains("目标"));
        assertTrue(plain.contains("内容"));
    }
}
