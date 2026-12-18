package com.company.sdp.module.m1demand.controller;

import com.company.sdp.module.m1demand.application.AttachmentAppService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;

/**
 * 富文本图片内联读接口：免 JWT（img 无法带 Authorization），以 HMAC 签名换取访问权。
 */
@RestController
@RequestMapping("/api/v1/public/attachments")
@RequiredArgsConstructor
public class AttachmentPublicController {

    private final AttachmentAppService attachmentAppService;

    @GetMapping("/{attachmentId}/content")
    public ResponseEntity<byte[]> content(@PathVariable String attachmentId, @RequestParam String sig) {
        AttachmentAppService.InlineImage image = attachmentAppService.readInlineImage(attachmentId, sig);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(image.contentType()))
                .cacheControl(CacheControl.maxAge(Duration.ofDays(7)).cachePublic().immutable())
                .body(image.content());
    }
}
