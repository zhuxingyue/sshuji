package com.company.sdp.module.audit.application;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.company.sdp.common.PageResult;
import com.company.sdp.module.audit.entity.AuditLog;
import com.company.sdp.module.audit.mapper.AuditLogMapper;
import com.company.sdp.security.UserPrincipal;
import com.company.sdp.security.SecurityUtils;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.time.LocalDateTime;

/**
 * 审计骨架：所有写操作必须调用 record()，关键字段 user/module/action/biz_id/ip/trace_id。
 * audit_log 按 op_time 月分区，保留 ≥6 个月。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AuditService {

    private final AuditLogMapper auditLogMapper;

    public void record(String module, String action, String bizId, String detail) {
        try {
            AuditLog log = new AuditLog();
            UserPrincipal p = SecurityUtils.currentOrNull();
            if (p != null) {
                log.setUserId(p.getUserId());
                log.setUsername(p.getUsername());
            }
            log.setModule(module);
            log.setAction(action);
            log.setBizId(bizId);
            log.setDetail(detail);
            log.setIp(clientIp());
            log.setTraceId(traceId());
            log.setOpTime(LocalDateTime.now());
            auditLogMapper.insert(log);
        } catch (Exception e) {
            // 审计失败不得阻断主流程，但必须告警级日志留痕
            log.error("审计写入失败 module={} action={} bizId={}", module, action, bizId, e);
        }
    }

    public PageResult<AuditLog> page(long page, long pageSize, String module, String bizId, String keyword) {
        Page<AuditLog> p = auditLogMapper.selectPage(new Page<>(page, pageSize),
                new LambdaQueryWrapper<AuditLog>()
                        .eq(StringUtils.hasText(module), AuditLog::getModule, module)
                        .eq(StringUtils.hasText(bizId), AuditLog::getBizId, bizId)
                        .like(StringUtils.hasText(keyword), AuditLog::getUsername, keyword)
                        .orderByDesc(AuditLog::getOpTime));
        return PageResult.of(p);
    }

    private String clientIp() {
        ServletRequestAttributes attrs = (ServletRequestAttributes) RequestContextHolder.getRequestAttributes();
        if (attrs == null) {
            return "internal";
        }
        HttpServletRequest req = attrs.getRequest();
        String xff = req.getHeader("X-Forwarded-For");
        return StringUtils.hasText(xff) ? xff.split(",")[0].trim() : req.getRemoteAddr();
    }

    private String traceId() {
        ServletRequestAttributes attrs = (ServletRequestAttributes) RequestContextHolder.getRequestAttributes();
        if (attrs == null) {
            return null;
        }
        return attrs.getRequest().getHeader("X-Trace-Id");
    }
}
