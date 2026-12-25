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
    /** 长会话摘要压缩触发阈值（消息条数超过该值时对较早轮次生成摘要）。 */
    private static final int SUMMARY_TRIGGER = 32;
    private static final int SUMMARY_MAX_CHARS = 1800;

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
                        + "pinned, create_time AS createTime, update_time AS updateTime "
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
        return listSessions(userId, limit, null);
    }

    /** 会话列表：置顶优先、按最近更新倒序；keyword 同时匹配标题与会话消息内容。 */
    public List<Map<String, Object>> listSessions(String userId, int limit, String keyword) {
        int size = limit <= 0 || limit > 100 ? 50 : limit;
        String kw = keyword == null ? null : keyword.trim();
        StringBuilder sql = new StringBuilder(
                "SELECT session_id AS sessionId, title, role_code AS roleCode, context_type AS contextType, "
                        + "context_id AS contextId, message_count AS messageCount, pinned, create_time AS createTime, "
                        + "update_time AS updateTime FROM agent_session "
                        + "WHERE user_id = ? AND is_deleted = 0");
        List<Object> args = new ArrayList<>();
        args.add(userId);
        if (StringUtils.hasText(kw)) {
            String like = "%" + escapeLike(kw.length() > 50 ? kw.substring(0, 50) : kw) + "%";
            sql.append(" AND (title LIKE ? OR session_id IN (SELECT session_id FROM agent_message "
                    + "WHERE content LIKE ? AND role IN ('user','assistant')))");
            args.add(like);
            args.add(like);
        }
        sql.append(" ORDER BY pinned DESC, update_time DESC LIMIT ?");
        args.add(size);
        return bizJdbc.queryForList(sql.toString(), args.toArray());
    }

    /** 会话重命名（不改 update_time，避免影响最近会话排序）。 */
    public Map<String, Object> renameSession(String sessionId, String userId, String title) {
        requireOwned(sessionId, userId);
        if (!StringUtils.hasText(title)) {
            throw BizException.badRequest("会话标题不能为空");
        }
        String safe = title.replaceAll("\\s+", " ").trim();
        if (safe.length() > 60) {
            safe = safe.substring(0, 60);
        }
        bizJdbc.update("UPDATE agent_session SET title = ? WHERE session_id = ? AND user_id = ? AND is_deleted = 0",
                safe, sessionId, userId);
        return requireOwned(sessionId, userId);
    }

    /** 会话置顶/取消置顶。 */
    public Map<String, Object> pinSession(String sessionId, String userId, boolean pinned) {
        requireOwned(sessionId, userId);
        bizJdbc.update("UPDATE agent_session SET pinned = ? WHERE session_id = ? AND user_id = ? AND is_deleted = 0",
                pinned ? 1 : 0, sessionId, userId);
        return requireOwned(sessionId, userId);
    }

    /** 导出会话为 Markdown 文本（含工具步骤与高危确认记录摘要）。 */
    public String exportMarkdown(String sessionId, String userId) {
        Map<String, Object> detail = detail(sessionId, userId);
        Map<?, ?> session = detail.get("session") instanceof Map<?, ?> sm ? sm : Map.of();
        Object rawMessages = detail.get("messages");
        List<?> messages = rawMessages instanceof List<?> list ? list : List.of();
        StringBuilder sb = new StringBuilder();
        sb.append("# ").append(textOr(session.get("title"), "AI 对话")).append("\n\n");
        sb.append("- 会话ID：").append(sessionId).append("\n");
        sb.append("- 创建时间：").append(textOr(session.get("createTime"), "-")).append("\n");
        sb.append("- 最近更新：").append(textOr(session.get("updateTime"), "-")).append("\n");
        sb.append("- 角色技能：").append(textOr(session.get("roleCode"), "-")).append("\n\n");
        for (Object item : messages) {
            if (!(item instanceof Map<?, ?> m)) {
                continue;
            }
            boolean user = "user".equals(String.valueOf(m.get("role")));
            sb.append("## ").append(user ? "用户" : "AI 助手");
            if (m.get("createTime") != null) {
                sb.append("（").append(m.get("createTime")).append("）");
            }
            sb.append("\n\n").append(textOr(m.get("content"), "")).append("\n\n");
            if (!user && m.get("meta") instanceof Map<?, ?> meta) {
                if (meta.get("tools") instanceof List<?> tools && !tools.isEmpty()) {
                    sb.append("工具步骤：\n");
                    for (Object t : tools) {
                        if (!(t instanceof Map<?, ?> tm)) {
                            continue;
                        }
                        sb.append("- ").append(textOr(tm.get("label"), tm.get("name")))
                                .append(" [").append(textOr(tm.get("phase"), "-")).append("] ")
                                .append(textOr(tm.get("summary"), "")).append("\n");
                    }
                    sb.append("\n");
                }
                if (meta.get("confirms") instanceof List<?> confirms && !confirms.isEmpty()) {
                    sb.append("高危确认记录：\n");
                    for (Object c : confirms) {
                        if (!(c instanceof Map<?, ?> cm)) {
                            continue;
                        }
                        sb.append("- ").append(textOr(cm.get("label"), cm.get("tool")))
                                .append("：").append(textOr(cm.get("summary"), "")).append("\n");
                    }
                    sb.append("\n");
                }
            }
        }
        return sb.toString();
    }

    /** 读取长会话摘要（较早轮次压缩内容，供多轮上下文注入）。 */
    public String summary(String sessionId) {
        if (!StringUtils.hasText(sessionId)) {
            return null;
        }
        List<Map<String, Object>> rows = bizJdbc.queryForList(
                "SELECT summary FROM agent_session WHERE session_id = ? LIMIT 1", sessionId);
        if (rows.isEmpty() || rows.get(0).get("summary") == null) {
            return null;
        }
        return String.valueOf(rows.get(0).get("summary"));
    }

    /**
     * 长会话摘要压缩：消息条数超过阈值时，对最近 HISTORY_LIMIT 条之前的较早轮次生成摘要，
     * 落 agent_session.summary / summary_upto_id（原始消息保留），避免多轮上下文成本线性增长。
     */
    public boolean maybeSummarize(String sessionId) {
        if (!StringUtils.hasText(sessionId)) {
            return false;
        }
        Integer count = bizJdbc.queryForObject(
                "SELECT COUNT(*) FROM agent_message WHERE session_id = ?", Integer.class, sessionId);
        if (count == null || count <= SUMMARY_TRIGGER) {
            return false;
        }
        List<Map<String, Object>> boundaryRows = bizJdbc.queryForList(
                "SELECT message_id AS messageId FROM agent_message WHERE session_id = ? ORDER BY message_id DESC LIMIT 1 OFFSET ?",
                sessionId, HISTORY_LIMIT);
        if (boundaryRows.isEmpty() || !(boundaryRows.get(0).get("messageId") instanceof Number boundaryNum)) {
            return false;
        }
        long boundary = boundaryNum.longValue();
        List<Map<String, Object>> sessionRows = bizJdbc.queryForList(
                "SELECT summary_upto_id AS upto FROM agent_session WHERE session_id = ? LIMIT 1", sessionId);
        if (!sessionRows.isEmpty() && sessionRows.get(0).get("upto") instanceof Number upto
                && upto.longValue() >= boundary) {
            return false;
        }
        List<Map<String, Object>> questions = bizJdbc.queryForList(
                "SELECT content FROM agent_message WHERE session_id = ? AND message_id <= ? AND role = 'user' "
                        + "AND content IS NOT NULL AND content <> '' ORDER BY message_id ASC LIMIT 60",
                sessionId, boundary);
        if (questions.isEmpty()) {
            return false;
        }
        List<String> points = new ArrayList<>();
        for (Map<String, Object> q : questions) {
            String c = String.valueOf(q.get("content")).replaceAll("\\s+", " ").trim();
            if (c.length() > 60) {
                c = c.substring(0, 60) + "…";
            }
            points.add(c);
            if (points.size() >= 12) {
                break;
            }
        }
        StringBuilder sb = new StringBuilder("较早轮次共 ").append(Math.max(0, count - HISTORY_LIMIT))
                .append(" 条消息，用户主要提问：");
        for (int i = 0; i < points.size(); i++) {
            sb.append(i + 1).append(") ").append(points.get(i)).append("；");
        }
        String summary = sb.toString();
        if (summary.length() > SUMMARY_MAX_CHARS) {
            summary = summary.substring(0, SUMMARY_MAX_CHARS);
        }
        bizJdbc.update("UPDATE agent_session SET summary = ?, summary_upto_id = ? WHERE session_id = ?",
                summary, boundary, sessionId);
        return true;
    }

    /** 当前用户按日助手消息 Token 用量统计（用量看板）。 */
    public List<Map<String, Object>> usageByDay(String userId, int days) {
        int span = days <= 0 || days > 30 ? 7 : days;
        return bizJdbc.queryForList(
                "SELECT DATE_FORMAT(m.create_time, '%Y-%m-%d') AS day, COALESCE(SUM(m.tokens), 0) AS tokens, "
                        + "COUNT(*) AS messages FROM agent_message m JOIN agent_session s ON m.session_id = s.session_id "
                        + "WHERE s.user_id = ? AND m.role = 'assistant' "
                        + "AND m.create_time >= DATE_SUB(CURDATE(), INTERVAL " + (span - 1) + " DAY) "
                        + "GROUP BY DATE_FORMAT(m.create_time, '%Y-%m-%d') ORDER BY day DESC",
                userId);
    }

    /** 保留期清理：超过保留天数未更新的会话软删，并物理删除其消息。 */
    public Map<String, Integer> cleanupExpired(int retentionDays) {
        Map<String, Integer> result = new LinkedHashMap<>();
        result.put("sessions", 0);
        result.put("messages", 0);
        if (retentionDays <= 0) {
            return result;
        }
        List<String> sessionIds = bizJdbc.queryForList(
                "SELECT session_id FROM agent_session WHERE is_deleted = 0 "
                        + "AND update_time < DATE_SUB(NOW(), INTERVAL " + retentionDays + " DAY) LIMIT 500",
                String.class);
        if (sessionIds.isEmpty()) {
            return result;
        }
        int messages = 0;
        int sessions = 0;
        for (String sid : sessionIds) {
            messages += bizJdbc.update("DELETE FROM agent_message WHERE session_id = ?", sid);
            sessions += bizJdbc.update("UPDATE agent_session SET is_deleted = 1, summary = NULL, summary_upto_id = NULL, "
                    + "update_time = NOW(3) WHERE session_id = ?", sid);
        }
        result.put("sessions", sessions);
        result.put("messages", messages);
        return result;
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

    private String escapeLike(String keyword) {
        return keyword.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    private String textOr(Object value, Object fallback) {
        if (value == null) {
            return fallback == null ? "" : String.valueOf(fallback);
        }
        String text = String.valueOf(value);
        return text.isEmpty() && fallback != null ? String.valueOf(fallback) : text;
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
