package com.company.sdp.module.agent.application;

import com.company.sdp.module.audit.application.AuditService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * 迭代三 P2 收尾（ai-chat-governance）：AI 会话保留期清理任务。
 * 默认每天 03:30 执行：清理超过 sdp.agent.chat-retention-days 天未更新的会话
 * （会话软删 + 消息物理删除），retentionDays<=0 表示不清理。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AgentChatRetentionJob {

    private final AgentSessionService sessionService;
    private final AuditService auditService;

    @Value("${sdp.agent.chat-retention-days:90}")
    private int retentionDays;

    @Scheduled(cron = "${sdp.agent.chat-retention-cron:0 30 3 * * ?}")
    public void cleanupExpiredSessions() {
        try {
            Map<String, Integer> cleaned = sessionService.cleanupExpired(retentionDays);
            int sessions = cleaned.getOrDefault("sessions", 0);
            int messages = cleaned.getOrDefault("messages", 0);
            if (sessions > 0 || messages > 0) {
                auditService.record("agent", "chat.retention_cleanup", "agent_session",
                        "retentionDays=" + retentionDays + " sessions=" + sessions + " messages=" + messages);
                log.info("AI 会话保留期清理完成：retentionDays={} sessions={} messages={}",
                        retentionDays, sessions, messages);
            }
        } catch (Exception e) {
            log.warn("AI 会话保留期清理失败：{}", e.getMessage());
        }
    }
}
