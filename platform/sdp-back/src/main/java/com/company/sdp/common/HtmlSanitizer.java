package com.company.sdp.common;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.safety.Safelist;

/**
 * 富文本 HTML 白名单清洗：仅保留编辑器产出的结构化标签与内联样式，
 * 去除 script/style 标签、事件属性与非法协议，阻断存储型 XSS。
 * <p>内嵌图片既允许外部 http(s) 地址，也允许本站相对地址
 * （/api/v1/public/attachments/...，由 HMAC 签名保护）；
 * 相对地址在清洗前临时抬升为占位绝对地址，清洗后还原，
 * 从而既能通过 jsoup 协议校验，又能保持与环境无关的存储。</p>
 */
public final class HtmlSanitizer {

    /** 富文本长度上限（字符），防止超大文档拖慢存储与渲染 */
    private static final int MAX_LENGTH = 100_000;

    /** 内联图片相对路径前缀（与 AttachmentUrlSigner 保持一致） */
    private static final String IMAGE_PATH = "/api/v1/public/attachments/";
    private static final String IMAGE_PLACEHOLDER = "https://inline.sdp.local";

    private static final Safelist SAFELIST = Safelist.relaxed()
            .addTags("hr", "s", "del", "ins")
            // 编辑器用内联 style 表达对齐/缩进/颜色；事件属性(如 onclick)不在白名单内会被剔除
            .addAttributes(":all", "style")
            .addAttributes("td", "colspan", "rowspan")
            .addAttributes("th", "colspan", "rowspan")
            .addProtocols("a", "href", "http", "https", "mailto")
            .addProtocols("img", "src", "http", "https");

    private HtmlSanitizer() {
    }

    /** 清洗并返回安全 HTML；空输入返回 null。 */
    public static String clean(String html) {
        if (html == null || html.isBlank()) {
            return null;
        }
        String source = html.length() > MAX_LENGTH ? html.substring(0, MAX_LENGTH) : html;
        String lifted = liftInlineImages(source);
        String cleaned = Jsoup.clean(lifted, "", SAFELIST,
                new Document.OutputSettings().prettyPrint(false));
        return cleaned.replace(IMAGE_PLACEHOLDER + IMAGE_PATH, IMAGE_PATH);
    }

    /** 把本站图片相对地址抬升为占位绝对地址，避免被 jsoup 当作非法协议剔除。 */
    private static String liftInlineImages(String html) {
        return html
                .replace("src=\"" + IMAGE_PATH, "src=\"" + IMAGE_PLACEHOLDER + IMAGE_PATH)
                .replace("src='" + IMAGE_PATH, "src='" + IMAGE_PLACEHOLDER + IMAGE_PATH);
    }

    /** 去除标签后的纯文本摘要，供列表/审批页等纯文本场景使用。 */
    public static String toPlainText(String html) {
        if (html == null || html.isBlank()) {
            return null;
        }
        String text = Jsoup.parse(html).text().replaceAll("\\s+", " ").trim();
        return text.isEmpty() ? null : text;
    }
}
