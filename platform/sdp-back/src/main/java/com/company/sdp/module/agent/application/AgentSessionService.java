package com.company.sdp.module.agent.application;

import com.company.sdp.common.BizException;
import com.company.sdp.common.Ids;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 迭代四：AI 会话与消息持久化（agent_session / agent_message）。
 * 会话严格按用户隔离：查询/删除/续聊均校验归属；消息 meta_json 存工具步骤/卡片/确认记录。
 */
@Service
public class AgentSessionService {

    private static final int MAX_MESSAGES = 200;
    private static final int HISTORY_LIMIT = 16;

    private final JdbcTemplate bizJdbc;
    private final ObjectMapper objectMapper;

    public AgentSessionService(@Qualifier("bizJdbcTemplate") JdbcTemplate bizJdbc, ObjectMapper objectMapper) {
        this.bizJdbc = bizJdbc;
        this.objectMapper = objectMapper;
    }

    public String createSession(String userId, String title, String roleCode, String contextType, String contextId) {
        String sessionId = Ids.id("AS");
        String safeTitle = StringUtils.hasText(title) ? title.trim() : "新对话";
        if (safeTitle.length() > 60) {
            safeTitle = safeTitle.substring(0, 60) + "…";
        }
        bizJdbc.update("INSERT INTO agent_session (session_id, user_id, title, role_code, context_type, context_id, "
                        + "message_count, create_time, update_time, is_deleted) VALUES (?, ?, ?, ?, ?, ?, 0, NOW(3), NOW(3), 0)",
                sessionId, userId, safeTitle, trimToNull(roleCode), trimToNull(contextType), trimToNull(contextId));
        return sessionId;
    }

    public Map<String, Object> requireOwned(String sessionId, String userId) {
        if (!StringUtils.hasText(sessionId)) {
            throw BizException.badRequest("sessionId 不能为空");
        }
        List<Map<String, Object>> rows = bizJdbc.queryForList(
                "SELECT session_id AS sessionId, user_id AS userId, title, role_code AS roleCode, "
                        + "context_type AS contextType, context_id AS contextId, message_count AS messageCount, "
                        + "create_time AS createTime, update_time AS updateTime "
                        + "FROM agent_session WHERE session_id = ? AND is_deleted = 0 LIMIT 1",
                sessionId.trim());
        if (rows.isEmpty()) {
            throw BizException.notFound("会话不存在：" + sessionId);
        }
        Map<String, Object> row = rows.get(0);
        if (!userId.equals(String.valueOf(row.get("userId")))) {
            throw BizException.forbidden("无权访问他人会话");
        }
        return row;
    }

    public List<Map<String, Object>> listSessions(String userId, int limit) {
        int size = limit <= 0 || limit > 100 ? 50 : limit;
        List<Map<String, Object>> rows = bizJdbc.queryForList(
                "SELECT session_id AS sessionId, title, role_code AS roleCode, context_type AS contextType, "
                        + "context_id AS contextId, message_count AS messageCount, create_time AS createTime, "
                        + "update_time AS updateTime FROM agent_session "
                        + "WHERE user_id = ? AND is_deleted = 0 ORDER BY update_time DESC LIMIT ?",
                userId, size);
        return rows;
    }

    public Map<String, Object> detail(String sessionId, String userId) {
        Map<String, Object> session = requireOwned(sessionId, userId);
        List<Map<String, Object>> rows = bizJdbc.queryForList(
                "SELECT message_id AS messageId, role, content, meta_json AS metaJson, trace_id AS traceId, "
                        + "model, tokens, status, create_time AS createTime FROM agent_message "
                        + "WHERE session_id = ? ORDER BY message_id ASC LIMIT ?",
                sessionId, MAX_MESSAGES);
        List<Map<String, Object>> messages = new ArrayList<>(rows.size());
        for (Map<String, Object> row : rows) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("messageId", row.get("messageId"));
            item.put("role", row.get("role"));
            item.put("content", row.get("content"));
            item.put("meta", parseMeta(row.get("metaJson")));
            item.put("traceId", row.get("traceId"));
            item.put("model", row.get("model"));
            item.put("tokens", row.get("tokens"));
            item.put("status", row.get("status"));
            item.put("createTime", row.get("createTime"));
            messages.add(item);
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("session", session);
        result.put("messages", messages);
        return result;
    }

    /** 供 agent-service 多轮上下文使用：取最近 N 条 user/assistant 文本消息（按时间正序）。 */
    public List<Map<String, Object>> history(String sessionId, int limit) {
        int size = limit <= 0 || limit > 50 ? HISTORY_LIMIT : limit;
        List<Map<String, Object>> rows = bizJdbc.queryForList(
                "SELECT role, content FROM agent_message WHERE session_id = ? AND role IN ('user','assistant') "
                        + "AND content IS NOT NULL AND content <> '' ORDER BY message_id DESC LIMIT ?",
                sessionId, size);
        List<Map<String, Object>> out = new ArrayList<>(rows.size());
        for (int i = rows.size() - 1; i >= 0; i--) {
            Map<String, Object> row = rows.get(i);
            Map<String, Object> item = new LinkedHashMap<>();
            String content = String.valueOf(row.get("content"));
            item.put("role", String.valueOf(row.get("role")));
            item.put("content", content.length() > 3000 ? content.substring(0, 3000) + "…" : content);
            out.add(item);
        }
        return out;
    }

    public long appendUserMessage(String sessionId, String content) {
        long id = insertMessage(sessionId, "user", content, null, null, null, 0, "done");
        touchSession(sessionId, null, null, null, null, true);
        return id;
    }

    public long appendAssistantMessage(String sessionId, String content, Map<String, Object> meta,
                                       String traceId, String model, int tokens, String status) {
        long id = insertMessage(sessionId, "assistant", content == null ? "" : content, meta,
                traceId, model, tokens, status);
        touchSession(sessionId, null, null, null, null, true);
        return id;
    }

    public void updateSession(String sessionId, String title, String roleCode, String contextType, String contextId) {
        touchSession(sessionId, title, roleCode, contextType, contextId, false);
    }

    private long insertMessage(String sessionId, String role, String content, Object meta, String traceId,
                               String model, int tokens, String status) {
        String metaJson = meta == null ? null : toJson(meta);
        KeyHolder kh = new GeneratedKeyHolder();
        bizJdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "INSERT INTO agent_message (session_id, role, content, meta_json, trace_id, model, tokens, status, create_time) "
                            + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, NOW(3))", Statement.RETURN_GENERATED_KEYS);
            ps.setString(1, sessionId);
            ps.setString(2, role);
            ps.setString(3, content);
            ps.setString(4, metaJson);
            ps.setString(5, trimToNull(traceId));
            ps.setString(6, trimToNull(model));
            ps.setInt(7, Math.max(0, tokens));
            ps.setString(8, status == null ? "done" : status);
            return ps;
        }, kh);
        Number key = kh.getKey();
        return key == null ? 0L : key.longValue();
    }

    private void touchSession(String sessionId, String title, String roleCode, String contextType,
                              String contextId, boolean countMessage) {
        StringBuilder sql = new StringBuilder("UPDATE agent_session SET update_time = NOW(3)");
        List<Object> args = new ArrayList<>();
        if (countMessage) {
            sql.append(", message_count = message_count + 1");
        }
        if (StringUtils.hasText(title)) {
            String safeTitle = title.trim();
            if (safeTitle.length() > 120) {
                safeTitle = safeTitle.substring(0, 120);
            }
            sql.append(", title = ?");
            args.add(safeTitle);
        }
        if (StringUtils.hasText(roleCode)) {
            sql.append(", role_code = ?");
            args.add(roleCode.trim());
        }
        if (StringUtils.hasText(contextType)) {
            sql.append(", context_type = ?");
            args.add(contextType.trim());
        }
        if (StringUtils.hasText(contextId)) {
            sql.append(", context_id = ?");
            args.add(contextId.trim());
        }
        sql.append(" WHERE session_id = ? AND is_deleted = 0");
        args.add(sessionId);
        bizJdbc.update(sql.toString(), args.toArray());
    }

    public void deleteSession(String sessionId, String userId) {
        Map<String, Object> session = requireOwned(sessionId, userId);
        String id = String.valueOf(session.get("sessionId"));
        bizJdbc.update("UPDATE agent_session SET is_deleted = 1, update_time = NOW(3) WHERE session_id = ?", id);
    }

    /** 用首条消息生成会话标题（去掉换行与多余空白）。 */
    public String titleFromMessage(String message) {
        if (!StringUtils.hasText(message)) {
            return "新对话";
        }
        String oneLine = message.replaceAll("\\s+", " ").trim();
        return oneLine.length() > 24 ? oneLine.substring(0, 24) + "…" : oneLine;
    }

    private Object parseMeta(Object raw) {
        if (raw == null) {
            return new LinkedHashMap<>();
        }
        String text = String.valueOf(raw).trim();
        if (text.isEmpty()) {
            return new LinkedHashMap<>();
        }
        try {
            return objectMapper.readValue(text, new TypeReference<LinkedHashMap<String, Object>>() {
            });
        } catch (Exception e) {
            return new LinkedHashMap<>();
        }
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception e) {
            return "{}";
        }
    }

    private String trimToNull(String s) {
        if (s == null) {
            return null;
        }
        String t = s.trim();
        return t.isEmpty() ? null : t;
    }

    /** 当前时间（保留方法便于后续扩展消息时间线）。 */
    public LocalDateTime now() {
        return LocalDateTime.now();
    }
}
