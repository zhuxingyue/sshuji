package com.company.sdp.module.monitor.application;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.company.sdp.common.Ids;
import com.company.sdp.common.PageResult;
import com.company.sdp.module.audit.application.AuditService;
import com.company.sdp.module.monitor.entity.AlertRecord;
import com.company.sdp.module.monitor.entity.AlertRule;
import com.company.sdp.module.monitor.mapper.AlertRecordMapper;
import com.company.sdp.module.monitor.mapper.AlertRuleMapper;
import com.company.sdp.security.SecurityUtils;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.List;

/**
 * FR-10：任务失败 / 数据源异常 / 质量过低 → 落告警记录，支持认领与关闭。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AlertService {

    public static final String RULE_JOB_FAIL = "ar_job_fail";
    public static final String RULE_QUALITY = "ar_quality";
    public static final String RULE_EMPTY_BATCH = "ar_empty_batch";

    private final AlertRecordMapper recordMapper;
    private final AlertRuleMapper ruleMapper;
    private final AuditService auditService;

    public void raiseJobFailure(String jobId, String demandId, String content) {
        raise(RULE_JOB_FAIL, "P1", content, demandId, jobId);
    }

    /** 首次批次未取到数据：多为 SQL 条件/表名配置错误，需要人工介入。 */
    public void raiseEmptyBatch(String jobId, String demandId, String content) {
        raise(RULE_EMPTY_BATCH, "P2", content, demandId, jobId);
    }

    public void raise(String ruleId, String level, String content, String demandId, String jobId) {
        try {
            if (suppressed(ruleId, jobId)) {
                log.debug("告警抑制：规则 {} 任务 {} 在重复间隔内已有未关闭告警", ruleId, jobId);
                return;
            }
            AlertRecord r = new AlertRecord();
            r.setRecordId(Ids.id("AL"));
            r.setRuleId(ruleId);
            r.setDemandId(demandId);
            r.setJobId(jobId);
            r.setAlertTime(LocalDateTime.now());
            r.setLevel(level);
            r.setContent(content == null || content.length() <= 1000 ? content : content.substring(0, 1000));
            r.setHandleStatus("待处理");
            recordMapper.insert(r);
        } catch (Exception e) {
            // 告警落库失败不阻断任务执行
            log.error("告警写入失败 rule={} jobId={}", ruleId, jobId, e);
        }
    }

    /** 重复告警抑制：同一规则 + 任务在 repeat_interval 秒内只保留一条未关闭告警，避免分钟级任务刷屏。 */
    private boolean suppressed(String ruleId, String jobId) {
        if (!StringUtils.hasText(jobId)) {
            return false;
        }
        AlertRule rule = ruleMapper.selectById(ruleId);
        int interval = rule == null || rule.getRepeatInterval() == null ? 1800 : rule.getRepeatInterval();
        if (interval <= 0) {
            return false;
        }
        Long count = recordMapper.selectCount(new LambdaQueryWrapper<AlertRecord>()
                .eq(AlertRecord::getRuleId, ruleId)
                .eq(AlertRecord::getJobId, jobId)
                .ne(AlertRecord::getHandleStatus, "已关闭")
                .ge(AlertRecord::getAlertTime, LocalDateTime.now().minusSeconds(interval)));
        return count != null && count > 0;
    }

    public PageResult<AlertRecord> page(long page, long pageSize, String status, String level, String jobId) {
        Page<AlertRecord> p = recordMapper.selectPage(new Page<>(page, pageSize),
                new LambdaQueryWrapper<AlertRecord>()
                        .eq(StringUtils.hasText(status), AlertRecord::getHandleStatus, status)
                        .eq(StringUtils.hasText(level), AlertRecord::getLevel, level)
                        .eq(StringUtils.hasText(jobId), AlertRecord::getJobId, jobId)
                        .orderByDesc(AlertRecord::getAlertTime));
        return PageResult.of(p);
    }

    public List<AlertRecord> recent(int limit) {
        return recordMapper.selectList(new LambdaQueryWrapper<AlertRecord>()
                .eq(AlertRecord::getHandleStatus, "待处理")
                .orderByDesc(AlertRecord::getAlertTime)
                .last("limit " + Math.min(limit, 50)));
    }

    public AlertRecord claim(String recordId) {
        AlertRecord r = require(recordId);
        r.setHandleStatus("处理中");
        r.setClaimerId(SecurityUtils.userId());
        r.setClaimTime(LocalDateTime.now());
        recordMapper.updateById(r);
        auditService.record("alert", "claim", recordId, "认领告警");
        return r;
    }

    public AlertRecord close(String recordId) {
        AlertRecord r = require(recordId);
        r.setHandleStatus("已关闭");
        r.setCloseTime(LocalDateTime.now());
        recordMapper.updateById(r);
        auditService.record("alert", "close", recordId, "关闭告警");
        return r;
    }

    public List<AlertRule> rules() {
        return ruleMapper.selectList(new LambdaQueryWrapper<AlertRule>().orderByAsc(AlertRule::getLevel));
    }

    private AlertRecord require(String recordId) {
        AlertRecord r = recordMapper.selectById(recordId);
        if (r == null) {
            throw com.company.sdp.common.BizException.notFound("告警记录不存在：" + recordId);
        }
        return r;
    }
}
