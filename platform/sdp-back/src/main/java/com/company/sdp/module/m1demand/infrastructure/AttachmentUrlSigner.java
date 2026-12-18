package com.company.sdp.module.m1demand.infrastructure;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;

/**
 * 富文本图片访问签名：img 标签无法携带 Authorization 头，
 * 因此内联读接口走免登录路径，用 HMAC 签名保证不可遍历、不可伪造。
 */
@Component
public class AttachmentUrlSigner {

    private static final String PATH_PREFIX = "/api/v1/public/attachments/";

    private final byte[] secret;

    public AttachmentUrlSigner(@Value("${sdp.jwt.secret}") String secret) {
        this.secret = secret.getBytes(StandardCharsets.UTF_8);
    }

    /** 相对地址：随页面所在 origin 生效，避免环境切换后图片失效。 */
    public String signedUrl(String attachmentId) {
        return PATH_PREFIX + attachmentId + "/content?sig=" + sign(attachmentId);
    }

    public boolean verify(String attachmentId, String signature) {
        if (attachmentId == null || signature == null || signature.isEmpty()) {
            return false;
        }
        byte[] expected = sign(attachmentId).getBytes(StandardCharsets.UTF_8);
        byte[] actual = signature.getBytes(StandardCharsets.UTF_8);
        return MessageDigest.isEqual(expected, actual);
    }

    private String sign(String attachmentId) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            byte[] digest = mac.doFinal(("attachment:" + attachmentId).getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(digest).substring(0, 32);
        } catch (Exception e) {
            throw new IllegalStateException("附件签名失败：" + e.getMessage(), e);
        }
    }
}
