package com.company.sdp.module.m8schedule.application;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.company.sdp.common.BizException;
import com.company.sdp.common.Ids;
import com.company.sdp.common.PageResult;
import com.company.sdp.integration.queue.JobMessage;
import com.company.sdp.integration.queue.JobPublisher;
import com.company.sdp.module.audit.application.AuditService;
import com.company.sdp.module.m1demand.api.DemandApi;
import com.company.sdp.module.m1demand.application.DemandAppService;
import com.company.sdp.module.m1demand.entity.CollectDemand;
import com.company.sdp.module.m1demand.entity.FieldMapping;
import com.company.sdp.module.m1demand.entity.DemandSource;
import com.company.sdp.module.m1demand.mapper.DemandMapper;
import com.company.sdp.module.m3auth.entity.SysUser;
import com.company.sdp.module.m3auth.mapper.UserMapper;
import com.company.sdp.module.m8schedule.dto.JobDTO;
import com.company.sdp.module.m8schedule.entity.CollectJob;
import com.company.sdp.module.m8schedule.entity.WatermarkStore;
import com.company.sdp.module.m8schedule.mapper.JobMapper;
import com.company.sdp.module.m8schedule.mapper.WatermarkMapper;
import com.company.sdp.module.m8schedule.schedule.QuartzScheduleManager;
import com.company.sdp.module.result.infrastructure.ResultRepository;
import com.company.sdp.module.worker.application.JobRunService;
import com.company.sdp.security.SecurityUtils;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.quartz.CronExpression;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * M8：任务配置 / DAG 依赖 / Quartz 调度 / 手动触发 / 执行日志。
 * 建任务前置：需求已生效（合规门禁已在 M1 通过），Cron 合法，依赖无环。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class JobAppService {

    private final JobMapper jobMapper;
    private final WatermarkMapper watermarkMapper;
    private final DemandAppService demandAppService;
    private final DemandApi demandApi;
    private final JobPublisher jobPublisher;
    private final QuartzScheduleManager quartzScheduleManager;
    private final ResultRepository resultRepository;
    private final JobRunService jobRunService;
    private final AuditService auditService;
    private final UserMapper userMapper;
    private final DemandMapper demandMapper;
    private final ObjectMapper objectMapper;

    public PageResult<CollectJob> page(long page, long pageSize, String demandId, String status, String keyword) {
        Page<CollectJob> p = jobMapper.selectPage(new Page<>(page, pageSize),
                new LambdaQueryWrapper<CollectJob>()
                        .eq(StringUtils.hasText(demandId), CollectJob::getDemandId, demandId)
                        .eq(StringUtils.hasText(status), CollectJob::getJobStatus, status)
                        .and(StringUtils.hasText(keyword), w -> w
                                .like(CollectJob::getJobName, keyword)
                                .or().like(CollectJob::getJobId, keyword))
                        .orderByDesc(CollectJob::getCreateTime));
        PageResult<CollectJob> result = PageResult.of(p);
        fillOwnerNames(result.getList());
        return result;
    }

    /** 列表/详情展示：按 ownerId 填充创建人姓名（无对应用户时回退 ownerId）。 */
    private void fillOwnerNames(List<CollectJob> list) {
        if (list == null || list.isEmpty()) {
            return;
        }
        Set<String> ids = list.stream().map(CollectJob::getOwnerId)
                .filter(StringUtils::hasText).collect(Collectors.toSet());
        if (ids.isEmpty()) {
            return;
        }
        Map<String, String> names = new LinkedHashMap<>();
        for (SysUser u : userMapper.selectBatchIds(ids)) {
            names.put(u.getUserId(), StringUtils.hasText(u.getRealName()) ? u.getRealName() : u.getUsername());
        }
        for (CollectJob j : list) {
            j.setOwnerName(names.getOrDefault(j.getOwnerId(), j.getOwnerId()));
        }
    }

    public Map<String, Object> detail(String jobId) {
        CollectJob job = require(jobId);
        fillOwnerNames(List.of(job));
        Map<String, Object> vo = new LinkedHashMap<>();
        vo.put("job", job);
        List<WatermarkStore> watermarks = watermarkMapper.selectList(new LambdaQueryWrapper<WatermarkStore>()
                .eq(WatermarkStore::getJobId, jobId)
                .orderByAsc(WatermarkStore::getTableKey));
        // 多结果表：按表分别保存水位；watermark 保留默认表（或第一条）以兼容旧前端
        WatermarkStore watermark = watermarks.stream()
                .filter(w -> !StringUtils.hasText(w.getTableKey()))
                .findFirst()
                .orElse(watermarks.isEmpty() ? null : watermarks.get(0));
        vo.put("watermark", watermark);
        vo.put("watermarks", watermarks);
        vo.put("runtime", jobRunService.runtimeInfo(jobId));
        vo.put("scheduled", quartzScheduleManager.isScheduled(jobId));
        vo.put("recentLogs", resultRepository.pageLogs(jobId, null, 1, 10));
        vo.put("binding", StringUtils.hasText(job.getDemandSourceId())
                ? demandApi.binding(job.getDemandSourceId()) : null);
        return vo;
    }

    @Transactional
    public CollectJob create(JobDTO dto) {
        DemandApi.Binding binding = demandAppService.requireJobBinding(dto.getDemandId(), dto.getDemandSourceId());
        demandAppService.assertMappingsComplete(dto.getDemandId());
        validateEffectiveTableKeys(dto.getDemandId(), binding);
        validateCron(dto.getCronExpr());
        validateDependencies(dto.getDependsOn(), null);
        DemandApi.Snapshot demand = demandApi.load(dto.getDemandId());
        if (demand == null) {
            throw BizException.notFound("需求不存在：" + dto.getDemandId());
        }
        CollectJob job = new CollectJob();
        job.setJobId(Ids.jobId());
        job.setDemandId(dto.getDemandId());
        job.setSourceId(binding.sourceId());
        job.setDemandSourceId(binding.demandSourceId());
        job.setSourceKey(binding.sourceKey());
        job.setOwnerId(SecurityUtils.userId());
        apply(job, dto);
        jobMapper.insert(job);
        // 需求 ↔ 任务：建任务即关联，需求状态按绑定任务完成情况派生
        demandAppService.linkJob(job.getDemandId(), job.getJobId(), job.getDemandSourceId());
        quartzScheduleManager.sync(job);
        auditService.record("job", "create", job.getJobId(),
                "创建任务：" + job.getJobName() + "，Cron：" + job.getCronExpr()
                        + (StringUtils.hasText(job.getSourceKey()) ? "，数据源：" + job.getSourceKey() : ""));
        return job;
    }

    @Transactional
    public CollectJob update(String jobId, JobDTO dto) {
        CollectJob job = require(jobId);
        SecurityUtils.assertOwnerOrAdmin(job.getOwnerId(), "仅可编辑本人创建的任务");
        String oldDemandId = job.getDemandId();
        boolean demandChanged = !oldDemandId.equals(dto.getDemandId());
        DemandApi.Binding binding = demandChanged
                ? demandAppService.requireJobBinding(dto.getDemandId(), dto.getDemandSourceId())
                : resolveUpdateBinding(job, dto.getDemandSourceId());
        demandAppService.assertMappingsComplete(dto.getDemandId());
        validateEffectiveTableKeys(dto.getDemandId(), binding);
        validateCron(dto.getCronExpr());
        validateDependencies(dto.getDependsOn(), jobId);
        DemandApi.Snapshot demand = demandApi.load(dto.getDemandId());
        if (demand == null) {
            throw BizException.notFound("需求不存在：" + dto.getDemandId());
        }
        job.setDemandId(dto.getDemandId());
        job.setSourceId(binding.sourceId());
        job.setDemandSourceId(binding.demandSourceId());
        job.setSourceKey(binding.sourceKey());
        apply(job, dto);
        jobMapper.updateById(job);
        if (demandChanged) {
            demandAppService.unlinkJob(jobId);
            demandAppService.linkJob(dto.getDemandId(), jobId, binding.demandSourceId());
        }
        quartzScheduleManager.sync(job);
        auditService.record("job", "update", jobId, "更新任务：" + job.getJobName());
        return job;
    }

    /**
     * 编辑任务时解析数据源绑定：未指定则保持原绑定（兼容未传 demandSourceId 的旧前端）；
     * 指定且变更时要求目标绑定属于同需求、启用且尚未被其他任务占用。
     */
    private DemandApi.Binding resolveUpdateBinding(CollectJob job, String requestedBindingId) {
        DemandApi.Binding current = currentBinding(job);
        if (!StringUtils.hasText(requestedBindingId)
                || Objects.equals(requestedBindingId, current == null ? null : current.demandSourceId())) {
            if (current == null) {
                throw BizException.conflict("需求未关联数据源，请先关联数据源后再配置采集任务");
            }
            return current;
        }
        List<DemandSource> list = demandAppService.bindings(job.getDemandId());
        DemandSource target = list.stream()
                .filter(b -> requestedBindingId.equals(b.getDemandSourceId()))
                .findFirst()
                .orElseThrow(() -> BizException.badRequest("数据源绑定不属于该需求：" + requestedBindingId));
        if (!"启用".equals(target.getStatus())) {
            throw BizException.conflict("数据源绑定已停用：" + target.getSourceKey());
        }
        if (demandAppService.bindingJobCount(target.getDemandSourceId()) > 0) {
            throw BizException.conflict("数据源绑定已关联其他任务：" + target.getSourceKey());
        }
        return new DemandApi.Binding(target.getDemandSourceId(), target.getDemandId(), target.getSourceId(),
                target.getSourceKey(), target.getSourceConfig(), target.getSortNo(), target.getStatus());
    }

    private DemandApi.Binding currentBinding(CollectJob job) {
        if (StringUtils.hasText(job.getDemandSourceId())) {
            DemandApi.Binding b = demandApi.binding(job.getDemandSourceId());
            if (b != null) {
                return b;
            }
        }
        DemandApi.Snapshot demand = demandApi.load(job.getDemandId());
        if (demand == null || !StringUtils.hasText(demand.sourceId())) {
            return null;
        }
        return new DemandApi.Binding(null, demand.demandId(), demand.sourceId(),
                StringUtils.hasText(job.getSourceKey()) ? job.getSourceKey() : "default",
                demand.sourceConfig(), 1, "启用");
    }

    /** 多源按源分表：校验有效 tableKey 合法且长度 ≤40（避免 metaId 64 截断冲突）。 */
    private void validateEffectiveTableKeys(String demandId, DemandApi.Binding binding) {
        if (binding == null || binding.defaultSource()) {
            return;
        }
        List<FieldMapping> list = demandAppService.mappings(demandId);
        for (FieldMapping fm : list) {
            String effective = DemandApi.effectiveTableKey(binding.sourceKey(), fm.getTableKey());
            if (effective.length() > 40 || !effective.matches("[A-Za-z0-9_]+")) {
                throw BizException.badRequest("数据源标识与结果表键拼接后不合法或超长（≤40）：" + effective);
            }
        }
    }

    @Transactional
    public CollectJob toggle(String jobId, boolean enabled) {
        CollectJob job = require(jobId);
        SecurityUtils.assertOwnerOrAdmin(job.getOwnerId(), "仅可启停本人创建的任务");
        if (enabled) {
            demandAppService.assertMappingsComplete(job.getDemandId());
        }
        job.setJobStatus(enabled ? "启用" : "停用");
        jobMapper.updateById(job);
        quartzScheduleManager.sync(job);
        auditService.record("job", "toggle", jobId, (enabled ? "启用" : "停用") + "任务");
        return job;
    }

    @Transactional
    public void delete(String jobId) {
        CollectJob job = require(jobId);
        SecurityUtils.assertOwnerOrAdmin(job.getOwnerId(), "仅可删除本人创建的任务");
        quartzScheduleManager.remove(jobId);
        jobMapper.deleteById(jobId);
        // 解除需求关联，需求状态回退到「采集中」
        demandAppService.unlinkJob(jobId);
        auditService.record("job", "delete", jobId, "删除任务");
    }

    /** 手动触发：同步校验依赖，异步投递执行。 */
    public Map<String, Object> run(String jobId) {
        CollectJob job = require(jobId);
        SecurityUtils.assertOwnerOrAdmin(job.getOwnerId(), "仅可执行本人创建的任务");
        // 手动触发不受任务启停状态限制（停用仅代表不参与 Quartz 定时调度）
        demandAppService.assertMappingsComplete(job.getDemandId());
        String unmet = unmetDependency(job);
        if (unmet != null) {
            throw BizException.conflict("前置任务未成功：" + unmet);
        }
        String traceId = Ids.traceId();
        String batchNo = Ids.batchNo(jobId);
        jobPublisher.publish(new JobMessage(jobId, traceId, batchNo,
                StringUtils.hasText(job.getExecTypeDefault()) ? job.getExecTypeDefault() : "manual",
                "MANUAL", 0));
        auditService.record("job", "run", jobId, "手动触发任务，批次 " + batchNo);
        Map<String, Object> vo = new LinkedHashMap<>();
        vo.put("jobId", jobId);
        vo.put("traceId", traceId);
        vo.put("batchNo", batchNo);
        return vo;
    }

    /** Quartz 回调入口：只投递，不阻塞调度线程。 */
    public void triggerByCron(String jobId) {
        CollectJob job = jobMapper.selectById(jobId);
        if (job == null || !"启用".equals(job.getJobStatus())) {
            return;
        }
        String traceId = Ids.traceId();
        String batchNo = Ids.batchNo(jobId);
        String execType = StringUtils.hasText(job.getExecTypeDefault()) ? job.getExecTypeDefault() : "manual";
        String unmet = unmetDependency(job);
        if (unmet != null) {
            log.info("任务 {} 前置未就绪（{}），本次调度跳过", jobId, unmet);
            jobRunService.recordSkipped(job, traceId, batchNo, "前置任务未就绪：" + unmet, execType, "CRON");
            return;
        }
        try {
            demandAppService.assertMappingsComplete(job.getDemandId());
        } catch (BizException e) {
            log.warn("任务 {} 对应需求技术映射不完整（{}），本次调度跳过", jobId, e.getMessage());
            jobRunService.recordSkipped(job, traceId, batchNo, "技术映射不完整：" + e.getMessage(), execType, "CRON");
            return;
        }
        jobPublisher.publish(new JobMessage(jobId, traceId, batchNo, execType, "CRON", 0));
    }

    public PageResult<Map<String, Object>> logs(String jobId, long page, long pageSize) {
        List<Map<String, Object>> list = resultRepository.pageLogs(jobId, null, page, pageSize);
        long total = resultRepository.countLogs(jobId, null);
        return PageResult.of(list, total, page, pageSize);
    }

    public CollectJob require(String jobId) {
        CollectJob job = jobMapper.selectById(jobId);
        if (job == null) {
            throw BizException.notFound("任务不存在：" + jobId);
        }
        return job;
    }

    /** 迭代二：DAG 可视化编排数据（节点 + 依赖边）。 */
    public Map<String, Object> dag() {
        List<CollectJob> jobs = jobMapper.selectList(new LambdaQueryWrapper<CollectJob>()
                .orderByAsc(CollectJob::getCreateTime));
        fillOwnerNames(jobs);
        Map<String, String> demandNames = demandNamesOf(jobs);
        Map<String, CollectJob> byId = new LinkedHashMap<>();
        for (CollectJob j : jobs) {
            byId.put(j.getJobId(), j);
        }
        List<Map<String, Object>> nodes = new ArrayList<>();
        List<Map<String, Object>> edges = new ArrayList<>();
        Set<String> edgeSeen = new HashSet<>();
        int enabled = 0;
        for (CollectJob j : jobs) {
            if ("启用".equals(j.getJobStatus())) {
                enabled++;
            }
            List<String> deps = parseDeps(j.getDependsOn());
            Map<String, Object> node = new LinkedHashMap<>();
            node.put("jobId", j.getJobId());
            node.put("jobName", j.getJobName());
            node.put("demandId", j.getDemandId());
            node.put("demandName", demandNames.getOrDefault(j.getDemandId(), j.getDemandId()));
            node.put("sourceId", j.getSourceId());
            node.put("demandSourceId", j.getDemandSourceId());
            node.put("sourceKey", j.getSourceKey());
            node.put("cronExpr", j.getCronExpr());
            node.put("jobStatus", j.getJobStatus());
            node.put("lastExecStatus", j.getLastExecStatus());
            node.put("lastExecTime", j.getLastExecTime());
            node.put("ownerId", j.getOwnerId());
            node.put("ownerName", j.getOwnerName());
            node.put("concurrency", j.getConcurrency());
            node.put("timeout", j.getTimeout());
            node.put("retryTimes", j.getRetryTimes());
            node.put("dependsOn", deps);
            nodes.add(node);
            for (String depId : deps) {
                CollectJob dep = byId.get(depId);
                if (dep == null || !edgeSeen.add(depId + "->" + j.getJobId())) {
                    continue;
                }
                Map<String, Object> edge = new LinkedHashMap<>();
                edge.put("id", depId + "->" + j.getJobId());
                edge.put("from", depId);
                edge.put("to", j.getJobId());
                edge.put("fromName", dep.getJobName());
                edge.put("toName", j.getJobName());
                edges.add(edge);
            }
        }
        Map<String, Object> vo = new LinkedHashMap<>();
        vo.put("nodes", nodes);
        vo.put("edges", edges);
        vo.put("total", jobs.size());
        vo.put("enabled", enabled);
        return vo;
    }

    /** 迭代二：仅更新任务 DAG 依赖（可视化编排器保存连线）。 */
    @Transactional
    public CollectJob updateDependencies(String jobId, List<String> dependsOn) {
        CollectJob job = require(jobId);
        SecurityUtils.assertOwnerOrAdmin(job.getOwnerId(), "仅可编辑本人创建的任务的依赖");
        List<String> deps = dependsOn == null ? List.of()
                : dependsOn.stream().filter(StringUtils::hasText).distinct().toList();
        validateDependencies(deps, jobId);
        job.setDependsOn(writeJson(deps));
        job.setUpdateTime(LocalDateTime.now());
        jobMapper.updateById(job);
        auditService.record("job", "dependency_update", jobId,
                "更新任务依赖：" + (deps.isEmpty() ? "无" : String.join("、", deps)));
        fillOwnerNames(List.of(job));
        return job;
    }

    /** 迭代二：调度甘特时间轴 + 冲突检测（同任务并发 / 同数据源抢占 / 同需求重叠）。 */
    public Map<String, Object> timeline(int hours) {
        int span = Math.min(Math.max(hours, 1), 72);
        LocalDateTime now = LocalDateTime.now().truncatedTo(ChronoUnit.SECONDS);
        LocalDateTime to = now.plusHours(span);
        List<CollectJob> jobs = jobMapper.selectList(new LambdaQueryWrapper<CollectJob>()
                .orderByAsc(CollectJob::getCreateTime));
        fillOwnerNames(jobs);
        Map<String, String> demandNames = demandNamesOf(jobs);
        DateTimeFormatter fmt = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
        ZoneId zone = ZoneId.systemDefault();
        List<TimelineSlot> internal = new ArrayList<>();
        int scheduledJobs = 0;
        int estimatedSlots = 0;
        for (CollectJob job : jobs) {
            if (!CronExpression.isValidExpression(job.getCronExpr())) {
                continue;
            }
            CronExpression ce;
            try {
                ce = new CronExpression(job.getCronExpr());
            } catch (java.text.ParseException e) {
                continue;
            }
            scheduledJobs++;
            long avgMs = 0;
            try {
                Map<String, Object> avg = resultRepository.jobAvgDuration(job.getJobId());
                if (avg != null && avg.get("avgDuration") instanceof Number n) {
                    avgMs = n.longValue();
                }
            } catch (Exception ignored) {
                // 无历史执行时按默认耗时估算
            }
            boolean estimated = avgMs <= 0;
            long durationMs = estimated ? 30000L : Math.max(avgMs, 1000L);
            boolean enabled = "启用".equals(job.getJobStatus());
            try {
                Date next = ce.getNextValidTimeAfter(Date.from(now.atZone(zone).toInstant()));
                int guard = 0;
                while (next != null && guard < 200) {
                    guard++;
                    LocalDateTime time = LocalDateTime.ofInstant(next.toInstant(), zone);
                    if (time.isAfter(to)) {
                        break;
                    }
                    long startMs = next.getTime();
                    long endMs = startMs + durationMs;
                    LocalDateTime endTime = LocalDateTime.ofInstant(Instant.ofEpochMilli(endMs), zone);
                    Map<String, Object> vo = new LinkedHashMap<>();
                    vo.put("jobId", job.getJobId());
                    vo.put("jobName", job.getJobName());
                    vo.put("demandId", job.getDemandId());
                    vo.put("demandName", demandNames.getOrDefault(job.getDemandId(), job.getDemandId()));
                    vo.put("sourceId", job.getSourceId());
                    vo.put("demandSourceId", job.getDemandSourceId());
                    vo.put("sourceKey", job.getSourceKey());
                    vo.put("cronExpr", job.getCronExpr());
                    vo.put("jobStatus", job.getJobStatus());
                    vo.put("lastExecStatus", job.getLastExecStatus());
                    vo.put("start", time.format(fmt));
                    vo.put("end", endTime.format(fmt));
                    vo.put("startMs", startMs);
                    vo.put("endMs", endMs);
                    vo.put("durationMs", durationMs);
                    vo.put("estimated", estimated);
                    internal.add(new TimelineSlot(job.getJobId(), job.getJobName(), job.getDemandId(), job.getSourceId(),
                            job.getDemandSourceId(), job.getSourceKey(),
                            enabled, startMs, endMs, vo));
                    if (estimated && enabled) {
                        estimatedSlots++;
                    }
                    next = ce.getNextValidTimeAfter(next);
                }
            } catch (Exception ignored) {
                // Cron 表达式异常时跳过该任务
            }
        }
        internal.sort(Comparator.comparingLong(TimelineSlot::startMs));
        List<Map<String, Object>> slots = new ArrayList<>(internal.size());
        for (TimelineSlot s : internal) {
            slots.add(s.vo());
        }
        // 冲突检测（仅启用任务参与）
        List<Map<String, Object>> conflicts = new ArrayList<>();
        outer:
        for (int i = 0; i < internal.size(); i++) {
            TimelineSlot a = internal.get(i);
            if (!a.enabled()) {
                continue;
            }
            for (int j = i + 1; j < internal.size(); j++) {
                TimelineSlot b = internal.get(j);
                if (!b.enabled()) {
                    continue;
                }
                if (b.startMs() >= a.endMs()) {
                    break;
                }
                if (a.startMs() >= b.endMs()) {
                    continue;
                }
                String type;
                String severity;
                String suggestion;
                if (a.jobId().equals(b.jobId())) {
                    type = "同任务并发";
                    severity = "high";
                    suggestion = "调大 Cron 间隔或优化单次执行耗时，并确认任务并发度配置";
                } else if (StringUtils.hasText(a.sourceId()) && a.sourceId().equals(b.sourceId())) {
                    type = "数据源冲突";
                    severity = "high";
                    suggestion = "错开同一数据源上任务的调度时间或合并采集任务";
                } else if (StringUtils.hasText(a.demandId()) && a.demandId().equals(b.demandId())) {
                    // 多源：同需求不同数据源绑定同时执行不视为冲突（按源独立采集）
                    String aBinding = StringUtils.hasText(a.demandSourceId()) ? a.demandSourceId() : a.sourceKey();
                    String bBinding = StringUtils.hasText(b.demandSourceId()) ? b.demandSourceId() : b.sourceKey();
                    if (!Objects.equals(aBinding, bBinding)) {
                        continue;
                    }
                    type = "同需求任务重叠";
                    severity = "medium";
                    suggestion = "合并同需求的重复任务或错开执行时间";
                } else {
                    continue;
                }
                long overlapStart = Math.max(a.startMs(), b.startMs());
                long overlapEnd = Math.min(a.endMs(), b.endMs());
                Map<String, Object> c = new LinkedHashMap<>();
                c.put("type", type);
                c.put("severity", severity);
                c.put("jobA", Map.of("jobId", a.jobId(), "jobName", a.jobName()));
                c.put("jobB", Map.of("jobId", b.jobId(), "jobName", b.jobName()));
                c.put("start", LocalDateTime.ofInstant(Instant.ofEpochMilli(overlapStart), zone).format(fmt));
                c.put("end", LocalDateTime.ofInstant(Instant.ofEpochMilli(overlapEnd), zone).format(fmt));
                c.put("overlapMs", overlapEnd - overlapStart);
                c.put("sourceId", StringUtils.hasText(a.sourceId()) ? a.sourceId() : b.sourceId());
                c.put("suggestion", suggestion);
                conflicts.add(c);
                if (conflicts.size() >= 100) {
                    break outer;
                }
            }
        }
        // 小时级并发占用热力
        LocalDateTime bucketStart = now.truncatedTo(ChronoUnit.HOURS);
        List<Map<String, Object>> occupancy = new ArrayList<>();
        int peak = 0;
        String peakHour = null;
        DateTimeFormatter hourFmt = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:00");
        for (int i = 0; i < span; i++) {
            LocalDateTime bStart = bucketStart.plusHours(i);
            long bStartMs = bStart.atZone(zone).toInstant().toEpochMilli();
            long bEndMs = bStart.plusHours(1).atZone(zone).toInstant().toEpochMilli();
            int count = 0;
            for (TimelineSlot s : internal) {
                if (!s.enabled()) {
                    continue;
                }
                if (s.startMs() < bEndMs && s.endMs() > bStartMs) {
                    count++;
                }
            }
            Map<String, Object> b = new LinkedHashMap<>();
            b.put("hour", bStart.format(hourFmt));
            b.put("startMs", bStartMs);
            b.put("count", count);
            occupancy.add(b);
            if (count > peak) {
                peak = count;
                peakHour = bStart.format(hourFmt);
            }
        }
        Map<String, Object> stats = new LinkedHashMap<>();
        stats.put("jobs", jobs.size());
        stats.put("scheduledJobs", scheduledJobs);
        stats.put("slots", slots.size());
        stats.put("conflicts", conflicts.size());
        stats.put("estimatedSlots", estimatedSlots);
        stats.put("peakConcurrency", peak);
        stats.put("peakHour", peakHour);
        Map<String, Object> vo = new LinkedHashMap<>();
        vo.put("from", now.format(fmt));
        vo.put("to", to.format(fmt));
        vo.put("hours", span);
        vo.put("slots", slots);
        vo.put("occupancy", occupancy);
        vo.put("conflicts", conflicts);
        vo.put("stats", stats);
        return vo;
    }

    private record TimelineSlot(String jobId, String jobName, String demandId, String sourceId,
                                String demandSourceId, String sourceKey,
                                boolean enabled, long startMs, long endMs, Map<String, Object> vo) {
    }

    private Map<String, String> demandNamesOf(List<CollectJob> jobs) {
        Set<String> ids = jobs.stream().map(CollectJob::getDemandId)
                .filter(StringUtils::hasText).collect(Collectors.toSet());
        Map<String, String> names = new LinkedHashMap<>();
        if (!ids.isEmpty()) {
            for (CollectDemand d : demandMapper.selectBatchIds(ids)) {
                names.put(d.getDemandId(), d.getDemandName());
            }
        }
        return names;
    }

    private List<String> parseDeps(String dependsOn) {
        if (!StringUtils.hasText(dependsOn)) {
            return List.of();
        }
        try {
            return objectMapper.readValue(dependsOn,
                    new com.fasterxml.jackson.core.type.TypeReference<List<String>>() {
                    });
        } catch (Exception e) {
            return List.of();
        }
    }

    private void apply(CollectJob job, JobDTO dto) {
        job.setJobName(dto.getJobName());
        job.setCronExpr(dto.getCronExpr());
        job.setDependsOn(writeJson(dto.getDependsOn() == null ? List.of() : dto.getDependsOn()));
        job.setConcurrency(dto.getConcurrency() == null ? 1 : dto.getConcurrency());
        job.setRetryTimes(dto.getRetryTimes() == null ? 3 : dto.getRetryTimes());
        job.setRetryInterval(dto.getRetryInterval() == null ? 60 : dto.getRetryInterval());
        job.setTimeout(dto.getTimeout() == null ? 300 : dto.getTimeout());
        job.setNotifyUrl(dto.getNotifyUrl());
        job.setExecTypeDefault(StringUtils.hasText(dto.getExecTypeDefault()) ? dto.getExecTypeDefault() : "manual");
        if (StringUtils.hasText(dto.getJobStatus())) {
            job.setJobStatus(dto.getJobStatus());
        } else if (!StringUtils.hasText(job.getJobStatus())) {
            // 新建任务默认停用，需手动启用后才参与定时调度
            job.setJobStatus("停用");
        }
        if (job.getCreateTime() == null) {
            job.setCreateTime(LocalDateTime.now());
        }
        job.setUpdateTime(LocalDateTime.now());
    }

    private void validateCron(String cron) {
        if (!CronExpression.isValidExpression(cron)) {
            throw BizException.badRequest("Cron 表达式非法：" + cron);
        }
    }

    private String unmetDependency(CollectJob job) {
        if (!StringUtils.hasText(job.getDependsOn())) {
            return null;
        }
        try {
            List<String> deps = objectMapper.readValue(job.getDependsOn(), new com.fasterxml.jackson.core.type.TypeReference<List<String>>() {
            });
            for (String depId : deps) {
                CollectJob dep = jobMapper.selectById(depId);
                if (dep == null) {
                    return depId;
                }
                if (!"成功".equals(dep.getLastExecStatus())) {
                    return dep.getJobName();
                }
            }
            return null;
        } catch (Exception e) {
            return "依赖配置解析失败";
        }
    }

    private void validateDependencies(List<String> dependsOn, String selfId) {
        if (dependsOn == null || dependsOn.isEmpty()) {
            return;
        }
        Set<String> visited = new HashSet<>();
        for (String depId : dependsOn) {
            if (depId.equals(selfId)) {
                throw BizException.badRequest("任务不能依赖自身");
            }
            if (jobMapper.selectById(depId) == null) {
                throw BizException.badRequest("前置任务不存在：" + depId);
            }
            if (!visited.add(depId)) {
                throw BizException.badRequest("依赖列表存在重复：" + depId);
            }
        }
        if (selfId != null && hasCycle(selfId, dependsOn, new HashSet<>())) {
            throw BizException.badRequest("任务依赖存在环路");
        }
    }

    private boolean hasCycle(String current, List<String> deps, Set<String> path) {
        if (!path.add(current)) {
            return true;
        }
        for (String depId : deps) {
            CollectJob dep = jobMapper.selectById(depId);
            if (dep == null || !StringUtils.hasText(dep.getDependsOn())) {
                continue;
            }
            try {
                List<String> next = objectMapper.readValue(dep.getDependsOn(),
                        new com.fasterxml.jackson.core.type.TypeReference<List<String>>() {
                        });
                if (hasCycle(depId, next, path)) {
                    return true;
                }
            } catch (Exception ignored) {
                // 配置损坏时不阻断保存，由执行期跳过
            }
        }
        path.remove(current);
        return false;
    }

    private String writeJson(Object o) {
        try {
            return objectMapper.writeValueAsString(o);
        } catch (Exception e) {
            throw new IllegalStateException("依赖配置序列化失败", e);
        }
    }
}
