package com.company.sdp.module.m1demand.application;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.company.sdp.common.BizException;
import com.company.sdp.common.Ids;
import com.company.sdp.module.audit.application.AuditService;
import com.company.sdp.module.m1demand.entity.DemandAttachment;
import com.company.sdp.module.m1demand.infrastructure.AttachmentStorage;
import com.company.sdp.module.m1demand.infrastructure.AttachmentUrlSigner;
import com.company.sdp.module.m1demand.mapper.DemandAttachmentMapper;
import com.company.sdp.module.m1demand.mapper.DemandMapper;
import com.company.sdp.security.SecurityUtils;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 需求附件：对象存 MinIO/本地，元数据存 sdp_biz。
 * 登记页在需求创建前以 draftKey 暂存，提交需求时由 {@link #bind} 回填 demandId。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AttachmentAppService {

    /** 与 spring.servlet.multipart.max-file-size 保持一致 */
    private static final long MAX_FILE_SIZE = 20L * 1024 * 1024;

    /** 附件类型白名单：仅常见文档/表格/图片/压缩包，阻断可执行脚本与网页 */
    private static final Set<String> ALLOWED_EXT = Set.of(
            "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "md", "csv",
            "png", "jpg", "jpeg", "gif", "webp", "bmp",
            "zip", "rar", "7z", "json", "xml", "sql", "log");

    /** 用途：附件 / 富文本内嵌图片 */
    public static final String PURPOSE_ATTACHMENT = "attachment";
    public static final String PURPOSE_IMAGE = "image";

    /** 富文本图片比附件更轻：单张限 5MB，避免正文过大 */
    private static final long MAX_IMAGE_SIZE = 5L * 1024 * 1024;

    private static final Set<String> IMAGE_EXT = Set.of("png", "jpg", "jpeg", "gif", "webp", "bmp");

    private final DemandAttachmentMapper attachmentMapper;
    private final DemandMapper demandMapper;
    private final AttachmentStorage attachmentStorage;
    private final AttachmentUrlSigner urlSigner;
    private final AuditService auditService;

    /** 内联图片内容（ contentType + 字节） */
    public record InlineImage(String contentType, byte[] content) {
    }

    @Transactional
    public Map<String, Object> upload(MultipartFile file, String demandId, String draftKey) {
        return doUpload(file, demandId, draftKey, PURPOSE_ATTACHMENT, MAX_FILE_SIZE, ALLOWED_EXT,
                "附件", "文档/表格/图片/压缩包/文本");
    }

    /** 富文本内嵌图片：仅图片类型，返回带签名的相对地址供 img 引用。 */
    @Transactional
    public Map<String, Object> uploadImage(MultipartFile file, String demandId, String draftKey) {
        return doUpload(file, demandId, draftKey, PURPOSE_IMAGE, MAX_IMAGE_SIZE, IMAGE_EXT,
                "图片", "png/jpg/jpeg/gif/webp/bmp");
    }

    /** 免登录内联读：校验 HMAC 签名，且仅允许图片类型。 */
    public InlineImage readInlineImage(String attachmentId, String signature) {
        if (!urlSigner.verify(attachmentId, signature)) {
            throw BizException.forbidden("图片访问签名无效");
        }
        DemandAttachment entity = require(attachmentId);
        String contentType = StringUtils.hasText(entity.getContentType())
                ? entity.getContentType() : "application/octet-stream";
        if (!contentType.startsWith("image/")) {
            throw BizException.forbidden("仅富文本图片支持内联访问");
        }
        return new InlineImage(contentType, attachmentStorage.read(entity.getFileKey()));
    }

    private Map<String, Object> doUpload(MultipartFile file, String demandId, String draftKey,
                                         String purpose, long maxSize, Set<String> allowedExt,
                                         String label, String allowHint) {
        if (file == null || file.isEmpty()) {
            throw BizException.badRequest("请选择要上传的" + label);
        }
        if (file.getSize() > maxSize) {
            throw BizException.badRequest(label + "不能超过 " + (maxSize / 1024 / 1024) + "MB");
        }
        String fileName = StringUtils.hasText(file.getOriginalFilename())
                ? file.getOriginalFilename().trim() : purpose;
        String ext = extensionOf(fileName);
        if (!allowedExt.contains(ext)) {
            throw BizException.badRequest("不支持的" + label + "类型：" + (ext.isEmpty() ? fileName : ext)
                    + "，允许 " + allowHint);
        }
        boolean bound = StringUtils.hasText(demandId);
        if (bound) {
            // 直接查主表而非依赖 DemandAppService，避免与需求侧形成循环依赖
            com.company.sdp.module.m1demand.entity.CollectDemand demand = demandMapper.selectById(demandId);
            if (demand == null) {
                throw BizException.notFound("需求不存在：" + demandId);
            }
            SecurityUtils.assertOwnerOrAdmin(demand.getOwnerId(), "仅可操作本人创建的需求附件");
        } else if (!StringUtils.hasText(draftKey)) {
            throw BizException.badRequest("缺少 demandId 或 draftKey，无法定位附件归属");
        }

        String attachmentId = Ids.id("F");
        String scope = bound ? demandId : "draft-" + draftKey;
        String objectKey = "demand/" + scope + "/" + attachmentId + "." + ext;
        String contentType = StringUtils.hasText(file.getContentType())
                ? file.getContentType() : "application/octet-stream";
        byte[] content;
        try {
            content = file.getBytes();
        } catch (IOException e) {
            throw new IllegalStateException("附件读取失败：" + e.getMessage(), e);
        }
        String stored = attachmentStorage.store(objectKey, content, contentType);

        DemandAttachment entity = new DemandAttachment();
        entity.setAttachmentId(attachmentId);
        entity.setDemandId(bound ? demandId : null);
        entity.setDraftKey(bound ? null : draftKey);
        entity.setPurpose(purpose);
        entity.setFileName(fileName);
        entity.setFileKey(stored);
        entity.setContentType(contentType);
        entity.setFileSize(file.getSize());
        entity.setUploaderId(SecurityUtils.userId());
        entity.setCreateTime(LocalDateTime.now());
        entity.setIsDeleted(0);
        attachmentMapper.insert(entity);
        auditService.record("attachment", "upload", attachmentId,
                "上传" + label + "：" + fileName + "，" + file.getSize() + " 字节");
        return toVo(entity);
    }

    public List<Map<String, Object>> listByDemand(String demandId) {
        return attachmentMapper.selectList(new LambdaQueryWrapper<DemandAttachment>()
                        .eq(DemandAttachment::getDemandId, demandId)
                        .ne(DemandAttachment::getPurpose, PURPOSE_IMAGE)
                        .orderByDesc(DemandAttachment::getCreateTime))
                .stream().map(this::toVo).toList();
    }

    public List<Map<String, Object>> listByDraft(String draftKey) {
        return attachmentMapper.selectList(new LambdaQueryWrapper<DemandAttachment>()
                        .eq(DemandAttachment::getDraftKey, draftKey)
                        .ne(DemandAttachment::getPurpose, PURPOSE_IMAGE)
                        .orderByDesc(DemandAttachment::getCreateTime))
                .stream().map(this::toVo).toList();
    }

    public Map<String, Object> downloadUrl(String attachmentId) {
        DemandAttachment entity = require(attachmentId);
        Map<String, Object> vo = new LinkedHashMap<>();
        vo.put("attachmentId", entity.getAttachmentId());
        vo.put("fileName", entity.getFileName());
        vo.put("url", attachmentStorage.downloadUrl(entity.getFileKey()));
        return vo;
    }

    @Transactional
    public void delete(String attachmentId) {
        DemandAttachment entity = require(attachmentId);
        if (StringUtils.hasText(entity.getDemandId())) {
            com.company.sdp.module.m1demand.entity.CollectDemand demand = demandMapper.selectById(entity.getDemandId());
            if (demand != null) {
                SecurityUtils.assertOwnerOrAdmin(demand.getOwnerId(), "仅可删除本人创建的需求附件");
            }
        } else if (!SecurityUtils.isAdmin() && !SecurityUtils.userId().equals(entity.getUploaderId())) {
            throw BizException.forbidden("仅可删除本人上传的附件");
        }
        attachmentMapper.deleteById(attachmentId);
        auditService.record("attachment", "delete", attachmentId, "删除附件：" + entity.getFileName());
    }

    /** 需求创建/变更后，把草稿态或其它归属的附件改绑到当前需求。 */
    @Transactional
    public void bind(String demandId, List<String> attachmentIds, String draftKey) {
        if (attachmentIds != null) {
            for (String id : attachmentIds) {
                if (!StringUtils.hasText(id)) {
                    continue;
                }
                DemandAttachment entity = attachmentMapper.selectById(id);
                if (entity == null) {
                    continue;
                }
                entity.setDemandId(demandId);
                entity.setDraftKey(null);
                attachmentMapper.updateById(entity);
            }
        }
        // 富文本内嵌图片不随 attachmentIds 提交，按草稿会话整体回填
        if (StringUtils.hasText(draftKey)) {
            attachmentMapper.update(null, new LambdaUpdateWrapper<DemandAttachment>()
                    .eq(DemandAttachment::getDraftKey, draftKey)
                    .set(DemandAttachment::getDemandId, demandId)
                    .set(DemandAttachment::getDraftKey, null));
        }
    }

    public long countByDemand(String demandId) {
        return attachmentMapper.selectCount(new LambdaQueryWrapper<DemandAttachment>()
                .eq(DemandAttachment::getDemandId, demandId)
                .ne(DemandAttachment::getPurpose, PURPOSE_IMAGE));
    }

    private DemandAttachment require(String attachmentId) {
        DemandAttachment entity = attachmentMapper.selectById(attachmentId);
        if (entity == null) {
            throw BizException.notFound("附件不存在：" + attachmentId);
        }
        return entity;
    }

    private Map<String, Object> toVo(DemandAttachment entity) {
        Map<String, Object> vo = new LinkedHashMap<>();
        vo.put("attachmentId", entity.getAttachmentId());
        vo.put("demandId", entity.getDemandId());
        vo.put("fileName", entity.getFileName());
        vo.put("contentType", entity.getContentType());
        vo.put("fileSize", entity.getFileSize());
        vo.put("uploaderId", entity.getUploaderId());
        vo.put("createTime", entity.getCreateTime());
        vo.put("purpose", entity.getPurpose());
        // 富文本图片用签名的相对地址（长期有效）；普通附件仍用预签名下载地址
        vo.put("url", PURPOSE_IMAGE.equals(entity.getPurpose())
                ? urlSigner.signedUrl(entity.getAttachmentId())
                : attachmentStorage.downloadUrl(entity.getFileKey()));
        return vo;
    }

    private String extensionOf(String fileName) {
        int dot = fileName.lastIndexOf('.');
        if (dot < 0 || dot == fileName.length() - 1) {
            return "";
        }
        return fileName.substring(dot + 1).toLowerCase(Locale.ROOT);
    }
}
