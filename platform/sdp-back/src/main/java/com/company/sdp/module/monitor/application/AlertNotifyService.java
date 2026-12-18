package com.company.sdp.module.monitor.application;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.company.sdp.common.BizException;
import com.company.sdp.common.Ids;
import com.company.sdp.common.PageResult;
import com.company.sdp.module.monitor.entity.AlertNotifyLog;
import com.company.sdp.module.monitor.entity.AlertRecord;
import com.company.sdp.module.monitor.entity.AlertRule;
import com.company.sdp.module.monitor.entity.AlertSilence;
import com.company.sdp.module.monitor.mapper.AlertNotifyLogMapper;
import com.company.sdp.module.monitor.mapper.AlertRecordMapper;
import com.company.sdp.module.monitor.mapper.AlertRuleMapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 迭代二（FR-10）：告警通知渠道送达与重试。
 * - 规则 notify_channel 为渠道数组（LOG/WEBHOOK/EMAIL/IM/TICKET），告警产生后按 (alert_id, channel) 唯一生成通知记录；
 * - LOG 直接记为成功；HTTP 类渠道读取 sdp.alert.channels.* 端点地址，未配置记为「未配置」；
 * - 失败按 30s * 2^(n-1)（上限 10 分钟）退避重试，超过最大次数转「待人工处理」，支持手动补发；
 * - 命中静默窗口的通知记为「已静默」且不外发，窗口结束后不补发，人工补发时忽略静默窗口。
 */
@Slf4j
@Service
public class AlertNotifyService {

    public static final Set<String> CHANNELS = Set.of("LOG", "WEBHOOK", "EMAIL", "IM", "TICKET");

    private final AlertNotifyLogMapper notifyMapper;
    private final AlertRecordMapper recordMapper;
    private final AlertRuleMapper ruleMapper;
    private final AlertSilenceService silenceService;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();

    @Value("${sdp.alert.channels.webhook-url:}")
    private String webhookUrl;
    @Value("${sdp.alert.channels.email-url:}")
    private String emailUrl;
    @Value("${sdp.alert.channels.im-url:}")
    private String imUrl;
    @Value("${sdp.alert.channels.ticket-url:}")
    private String ticketUrl;
    @Value("${sdp.alert.notify.max-attempts:3}")
    private int maxAttempts;

    public AlertNotifyService(AlertNotifyLogMapper notifyMapper, AlertRecordMapper recordMapper,
                              AlertRuleMapper ruleMapper, AlertSilenceService silenceService,
                              ObjectMapper objectMapper) {
        this.notifyMapper = notifyMapper;
        this.recordMapper = recordMapper;
        this.ruleMapper = ruleMapper;
        this.silenceService = silenceService;
        this.objectMapper = objectMapper;
    }

    /** 渠道配置概览（前端规则编辑与渠道状态展示）。 */
    public List<Map<String, Object>> channels() {
        List<Map<String, Object>> list = new ArrayList<>();
        list.add(channelVo("LOG", "服务日志", true, "log"));
        list.add(channelVo("WEBHOOK", "Webhook 回调", StringUtils.hasText(webhookUrl), webhookUrl));
        list.add(channelVo("EMAIL", "邮件", StringUtils.hasText(emailUrl), emailUrl));
        list.add(channelVo("IM", "即时通讯", StringUtils.hasText(imUrl), imUrl));
        list.add(channelVo("TICKET", "工单系统", StringUtils.hasText(ticketUrl), ticketUrl));
        return list;
    }

    private Map<String, Object> channelVo(String channel, String label, boolean configured, String target) {
        Map<String, Object> vo = new LinkedHashMap<>();
        vo.put("channel", channel);
        vo.put("label", label);
        vo.put("configured", configured);
        vo.put("target", configured ? target : null);
        return vo;
    }

    /** 定时任务：为最近告警补齐通知记录。 */
    @Scheduled(initialDelayString = "${sdp.alert.notify.initial-delay-ms:15000}",
            fixedDelayString = "${sdp.alert.notify.poll-ms:15000}")
    public void syncAndDeliver() {
        try {
            syncFromAlerts();
        } catch (Exception e) {
            log.warn("告警通知同步失败：{}", e.getMessage());
        }
        try {
            deliverDue();
        } catch (Exception e) {
            log.warn("告警通知投递失败：{}", e.getMessage());
        }
    }

    /** 扫描最近 2 小时的告警，按规则渠道补建通知记录（唯一键防重）。 */
    public int syncFromAlerts() {
        LocalDateTime since = LocalDateTime.now().minusHours(2);
        List<AlertRecord> alerts = recordMapper.selectList(new LambdaQueryWrapper<AlertRecord>()
                .ge(AlertRecord::getAlertTime, since)
                .orderByDesc(AlertRecord::getAlertTime)
                .last("limit 200"));
        if (alerts.isEmpty()) {
            return 0;
        }
        Set<String> alertIds = new LinkedHashSet<>();
        for (AlertRecord a : alerts) {
            alertIds.add(a.getRecordId());
        }
        List<AlertNotifyLog> existing = notifyMapper.selectList(new LambdaQueryWrapper<AlertNotifyLog>()
                .in(AlertNotifyLog::getAlertId, alertIds));
        Set<String> known = new LinkedHashSet<>();
        for (AlertNotifyLog n : existing) {
            known.add(n.getAlertId() + "|" + n.getChannel());
        }
        int created = 0;
        for (AlertRecord alert : alerts) {
            AlertRule rule = StringUtils.hasText(alert.getRuleId()) ? ruleMapper.selectById(alert.getRuleId()) : null;
            if (rule != null && "停用".equals(rule.getStatus())) {
                continue;
            }
            List<String> channels = parseChannels(rule == null ? null : rule.getNotifyChannel());
            for (String channel : channels) {
                String key = alert.getRecordId() + "|" + channel;
                if (!known.add(key)) {
                    continue;
                }
                insertLog(alert, channel);
                created++;
            }
        }
        return created;
    }

    private void insertLog(AlertRecord alert, String channel) {
        LocalDateTime now = LocalDateTime.now();
        AlertNotifyLog n = new AlertNotifyLog();
        n.setNotifyId(Ids.id("NT"));
        n.setAlertId(alert.getRecordId());
        n.setRuleId(alert.getRuleId());
        n.setChannel(channel);
        n.setTarget("LOG".equals(channel) ? "log" : displayTarget(channel));
        n.setStatus("待发送");
        n.setAttemptCount(0);
        n.setCreateTime(now);
        n.setUpdateTime(now);
        try {
            notifyMapper.insert(n);
        } catch (Exception e) {
            // 并发下唯一键冲突忽略即可
            log.debug("告警通知记录已存在 alertId={} channel={}", alert.getRecordId(), channel);
        }
    }

    /** 查询到期的待发送/失败通知并投递。 */
    public int deliverDue() {
        LocalDateTime now = LocalDateTime.now();
        List<AlertNotifyLog> due = notifyMapper.selectList(new LambdaQueryWrapper<AlertNotifyLog>()
                .in(AlertNotifyLog::getStatus, List.of("待发送", "失败"))
                .and(w -> w.isNull(AlertNotifyLog::getNextRetryTime)
                        .or().le(AlertNotifyLog::getNextRetryTime, now))
                .orderByAsc(AlertNotifyLog::getCreateTime)
                .last("limit 50"));
        int handled = 0;
        for (AlertNotifyLog logItem : due) {
            deliver(logItem, false);
            handled++;
        }
        return handled;
    }

    private void deliver(AlertNotifyLog item, boolean force) {
        LocalDateTime now = LocalDateTime.now();
        if (!force) {
            AlertSilence hit = matchSilence(item);
            if (hit != null) {
                item.setStatus("已静默");
                item.setErrorMsg("命中静默窗口：" + hit.getName());
                item.setNextRetryTime(null);
                item.setSentTime(null);
                item.setUpdateTime(now);
                notifyMapper.updateById(item);
                log.info("告警通知已静默 notifyId={} window={}", item.getNotifyId(), hit.getSilenceId());
                return;
            }
        }
        int attempts = (item.getAttemptCount() == null ? 0 : item.getAttemptCount()) + 1;
        item.setAttemptCount(attempts);
        item.setUpdateTime(now);
        if ("LOG".equals(item.getChannel())) {
            item.setStatus("成功");
            item.setSentTime(now);
            item.setNextRetryTime(null);
            item.setErrorMsg(null);
            notifyMapper.updateById(item);
            log.info("告警通知（日志渠道）已送达 notifyId={} alertId={}", item.getNotifyId(), item.getAlertId());
            return;
        }
        String url = urlOf(item.getChannel());
        if (!StringUtils.hasText(url)) {
            item.setStatus("未配置");
            item.setErrorMsg("渠道 " + item.getChannel() + " 未配置通知地址");
            item.setNextRetryTime(null);
            notifyMapper.updateById(item);
            return;
        }
        try {
            AlertRecord alert = recordMapper.selectById(item.getAlertId());
            String body = objectMapper.writeValueAsString(payload(alert, item));
            int status = post(url, body);
            if (status >= 200 && status < 300) {
                item.setStatus("成功");
                item.setSentTime(now);
                item.setNextRetryTime(null);
                item.setErrorMsg(null);
                log.info("告警通知已送达 channel={} notifyId={} http={}", item.getChannel(), item.getNotifyId(), status);
            } else {
                fail(item, "HTTP " + status, attempts, now);
            }
        } catch (Exception e) {
            fail(item, e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage(), attempts, now);
        }
        notifyMapper.updateById(item);
    }

    /** 按告警维度匹配静默窗口（规则 / 任务 / 级别），未命中返回 null。 */
    private AlertSilence matchSilence(AlertNotifyLog item) {
        AlertRecord alert = StringUtils.hasText(item.getAlertId()) ? recordMapper.selectById(item.getAlertId()) : null;
        String jobId = alert == null ? null : alert.getJobId();
        String level = alert == null ? null : alert.getLevel();
        return silenceService.match(item.getRuleId(), jobId, level);
    }

    private void fail(AlertNotifyLog item, String error, int attempts, LocalDateTime now) {
        item.setErrorMsg(error.length() > 500 ? error.substring(0, 500) : error);
        if (attempts >= Math.max(maxAttempts, 1)) {
            item.setStatus("待人工处理");
            item.setNextRetryTime(null);
        } else {
            item.setStatus("失败");
            long delay = Math.min(600L, 30L * (1L << Math.min(attempts - 1, 10)));
            item.setNextRetryTime(now.plusSeconds(delay));
        }
    }

    private Map<String, Object> payload(AlertRecord alert, AlertNotifyLog item) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("event", "alert");
        body.put("notifyId", item.getNotifyId());
        body.put("alertId", item.getAlertId());
        body.put("ruleId", item.getRuleId());
        body.put("channel", item.getChannel());
        if (alert != null) {
            body.put("level", alert.getLevel());
            body.put("content", alert.getContent());
            body.put("demandId", alert.getDemandId());
            body.put("jobId", alert.getJobId());
            body.put("alertTime", alert.getAlertTime() == null ? null : alert.getAlertTime().toString());
            body.put("handleStatus", alert.getHandleStatus());
        }
        return body;
    }

    private int post(String url, String body) throws Exception {
        HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(5))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
        return resp.statusCode();
    }

    public PageResult<AlertNotifyLog> page(long page, long pageSize, String status, String alertId, String channel) {
        Page<AlertNotifyLog> p = notifyMapper.selectPage(new Page<>(page, pageSize),
                new LambdaQueryWrapper<AlertNotifyLog>()
                        .eq(StringUtils.hasText(status), AlertNotifyLog::getStatus, status)
                        .eq(StringUtils.hasText(alertId), AlertNotifyLog::getAlertId, alertId)
                        .eq(StringUtils.hasText(channel), AlertNotifyLog::getChannel, channel)
                        .orderByDesc(AlertNotifyLog::getCreateTime));
        PageResult<AlertNotifyLog> result = PageResult.of(p);
        enrich(result.getList());
        return result;
    }

    private void enrich(List<AlertNotifyLog> list) {
        if (list == null || list.isEmpty()) {
            return;
        }
        Set<String> alertIds = new LinkedHashSet<>();
        Set<String> ruleIds = new LinkedHashSet<>();
        for (AlertNotifyLog n : list) {
            if (StringUtils.hasText(n.getAlertId())) {
                alertIds.add(n.getAlertId());
            }
            if (StringUtils.hasText(n.getRuleId())) {
                ruleIds.add(n.getRuleId());
            }
        }
        Map<String, AlertRecord> alerts = new LinkedHashMap<>();
        if (!alertIds.isEmpty()) {
            for (AlertRecord r : recordMapper.selectBatchIds(alertIds)) {
                alerts.put(r.getRecordId(), r);
            }
        }
        Map<String, String> rules = new LinkedHashMap<>();
        if (!ruleIds.isEmpty()) {
            for (AlertRule r : ruleMapper.selectBatchIds(ruleIds)) {
                rules.put(r.getRuleId(), r.getRuleName());
            }
        }
        for (AlertNotifyLog n : list) {
            AlertRecord a = alerts.get(n.getAlertId());
            if (a != null) {
                n.setAlertContent(a.getContent());
                n.setAlertLevel(a.getLevel());
            }
            n.setRuleName(rules.getOrDefault(n.getRuleId(), n.getRuleId()));
        }
    }

    /** 手动补发/重试：重置重试计数并立即投递（人工操作忽略静默窗口）。 */
    public AlertNotifyLog retry(String notifyId) {
        AlertNotifyLog item = notifyMapper.selectById(notifyId);
        if (item == null) {
            throw BizException.notFound("通知记录不存在：" + notifyId);
        }
        if ("成功".equals(item.getStatus())) {
            throw BizException.conflict("该通知已送达，无需重试");
        }
        item.setStatus("待发送");
        item.setAttemptCount(0);
        item.setNextRetryTime(null);
        item.setErrorMsg(null);
        item.setUpdateTime(LocalDateTime.now());
        notifyMapper.updateById(item);
        deliver(item, true);
        enrich(List.of(item));
        return item;
    }

    /** 渠道连通性测试（规则编辑时验证渠道配置）。 */
    public Map<String, Object> test(String channel) {
        Map<String, Object> vo = new LinkedHashMap<>();
        vo.put("channel", channel);
        if (!CHANNELS.contains(channel)) {
            vo.put("ok", false);
            vo.put("message", "不支持的渠道：" + channel);
            return vo;
        }
        if ("LOG".equals(channel)) {
            vo.put("ok", true);
            vo.put("message", "日志渠道可用（输出到服务日志）");
            return vo;
        }
        String url = urlOf(channel);
        if (!StringUtils.hasText(url)) {
            vo.put("ok", false);
            vo.put("message", "渠道未配置通知地址（sdp.alert.channels）");
            return vo;
        }
        try {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("event", "alert.test");
            body.put("channel", channel);
            body.put("message", "数据采集平台告警渠道连通性测试");
            body.put("time", LocalDateTime.now().toString());
            int status = post(url, objectMapper.writeValueAsString(body));
            vo.put("ok", status >= 200 && status < 300);
            vo.put("httpStatus", status);
            vo.put("message", vo.get("ok").equals(Boolean.TRUE) ? "渠道连通正常" : "渠道返回 HTTP " + status);
        } catch (Exception e) {
            vo.put("ok", false);
            vo.put("message", "渠道调用失败：" + e.getMessage());
        }
        return vo;
    }

    public List<String> parseChannels(String notifyChannel) {
        List<String> channels = new ArrayList<>();
        if (StringUtils.hasText(notifyChannel)) {
            try {
                List<String> parsed = objectMapper.readValue(notifyChannel, new TypeReference<List<String>>() {
                });
                for (String c : parsed) {
                    if (StringUtils.hasText(c)) {
                        String up = c.trim().toUpperCase();
                        if (CHANNELS.contains(up) && !channels.contains(up)) {
                            channels.add(up);
                        }
                    }
                }
            } catch (Exception ignored) {
                for (String c : notifyChannel.split("[,;]")) {
                    String up = c.trim().toUpperCase();
                    if (CHANNELS.contains(up) && !channels.contains(up)) {
                        channels.add(up);
                    }
                }
            }
        }
        if (channels.isEmpty()) {
            channels.add("LOG");
        }
        return channels;
    }

    public String urlOf(String channel) {
        return switch (channel == null ? "" : channel.toUpperCase()) {
            case "WEBHOOK" -> webhookUrl;
            case "EMAIL" -> emailUrl;
            case "IM" -> imUrl;
            case "TICKET" -> ticketUrl;
            default -> "";
        };
    }

    private String displayTarget(String channel) {
        String url = urlOf(channel);
        return StringUtils.hasText(url) ? url : "";
    }
}
