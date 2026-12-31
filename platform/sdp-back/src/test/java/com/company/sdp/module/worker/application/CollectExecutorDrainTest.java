package com.company.sdp.module.worker.application;

import com.company.sdp.integration.datasource.SourceAdapter;
import com.company.sdp.integration.datasource.SourceAdapterFactory;
import com.company.sdp.module.compliance.application.MaskingService;
import com.company.sdp.module.m1demand.api.DemandApi;
import com.company.sdp.module.m2source.api.SourceApi;
import com.company.sdp.module.m8schedule.entity.CollectJob;
import com.company.sdp.module.m8schedule.entity.WatermarkStore;
import com.company.sdp.module.m8schedule.mapper.WatermarkMapper;
import com.company.sdp.module.monitor.application.AlertService;
import com.company.sdp.module.result.application.IngestPipeline;
import com.company.sdp.module.result.application.IngestService;
import com.company.sdp.module.result.application.ResultTableService;
import com.company.sdp.module.result.entity.ResultTableMeta;
import com.company.sdp.module.result.infrastructure.ResultRepository;
import com.company.sdp.module.webhook.application.WebhookService;
import com.company.sdp.module.worker.domain.DedupService;
import com.company.sdp.module.worker.domain.FieldMappingEngine;
import com.company.sdp.module.worker.domain.QualityChecker;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 多轮排空单测：首轮触发采集，后续轮次跳过触发只按推进后的水位读结果，直到取完或达到上限。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class CollectExecutorDrainTest {

    private static final String JOB_ID = "J1";
    private static final String DEMAND_ID = "D1";
    private static final String BATCH_NO = "B20261223000001";

    private DemandApi demandApi;
    private SourceApi sourceApi;
    private SourceAdapterFactory adapterFactory;
    private SourceAdapter adapter;
    private DedupService dedupService;
    private ResultRepository resultRepository;
    private ResultTableService resultTableService;
    private WatermarkMapper watermarkMapper;
    private AlertService alertService;
    private WebhookService webhookService;
    private MaskingService maskingService;
    private CollectExecutor executor;
    private Map<String, WatermarkStore> wmStore;

    @BeforeEach
    void setUp() {
        demandApi = mock(DemandApi.class);
        sourceApi = mock(SourceApi.class);
        adapterFactory = mock(SourceAdapterFactory.class);
        adapter = mock(SourceAdapter.class);
        dedupService = mock(DedupService.class);
        resultRepository = mock(ResultRepository.class);
        resultTableService = mock(ResultTableService.class);
        watermarkMapper = mock(WatermarkMapper.class);
        alertService = mock(AlertService.class);
        webhookService = mock(WebhookService.class);
        maskingService = mock(MaskingService.class);

        executor = new CollectExecutor(demandApi, sourceApi, adapterFactory,
                buildIngestService(), new QualityChecker(BigDecimal.valueOf(90)), resultRepository,
                watermarkMapper, alertService, webhookService, new ObjectMapper());
        ReflectionTestUtils.setField(executor, "maxFetchRows", 2);
        ReflectionTestUtils.setField(executor, "maxDrainRounds", 5);
        ReflectionTestUtils.setField(executor, "maxDrainSeconds", 240);

        stubCommon();
    }

    /** 入库链统一委托 IngestService → IngestPipeline（批次二改造）。 */
    private IngestService buildIngestService() {
        ObjectMapper mapper = new ObjectMapper();
        QualityChecker qualityChecker = new QualityChecker(BigDecimal.valueOf(90));
        IngestPipeline pipeline = new IngestPipeline(new FieldMappingEngine(mapper), dedupService,
                resultTableService, resultRepository, maskingService);
        return new IngestService(demandApi, pipeline, resultRepository, qualityChecker, webhookService,
                mock(JdbcTemplate.class), mapper, 5000);
    }

    private void stubCommon() {
        when(demandApi.load(DEMAND_ID)).thenReturn(new DemandApi.Snapshot(
                DEMAND_ID, "需求1", "采集中", "S1", "SERVICE", "u1", 1, null, "结果表"));
        when(sourceApi.checkAuthorization("S1"))
                .thenReturn(new SourceApi.AuthCheck(true, true, true, "SERVICE", "授权", "ok"));
        when(sourceApi.robots("S1")).thenReturn(new SourceApi.RobotsCheck("允许", null, null, null));
        when(adapterFactory.get("SERVICE")).thenReturn(adapter);

        ResultTableMeta meta = new ResultTableMeta();
        meta.setMetaId("m1");
        meta.setDemandId(DEMAND_ID);
        meta.setTableKey("live_t");
        meta.setTableName("r_d1_live_t");
        when(resultTableService.ensureTable(eq(DEMAND_ID), eq("live_t"), eq("live_t"), anyString(), anyList()))
                .thenReturn(meta);
        when(resultTableService.columnsOfMeta(meta))
                .thenReturn(List.of(new ResultTableService.ColumnDef("title", "c_title", "STRING", "标题")));

        when(dedupService.filter(anyString(), any(), any()))
                .thenAnswer(inv -> new DedupService.DedupResult(
                        ((FieldMappingEngine.TransformResult) inv.getArgument(1)).rows(), 0));
        when(dedupService.stableMd5(anyMap(), any())).thenReturn("md5");
        when(maskingService.encryptIfSecret(anyString(), anyString(), anyString()))
                .thenAnswer(inv -> inv.getArgument(2));
        when(maskingService.maskColumns(anyMap(), anyMap())).thenAnswer(inv -> inv.getArgument(0));

        wmStore = new HashMap<>();
        when(watermarkMapper.selectList(any()))
                .thenAnswer(inv -> new ArrayList<>(wmStore.values()));
        when(watermarkMapper.selectById(anyString()))
                .thenAnswer(inv -> wmStore.get(inv.getArgument(0)));
        when(watermarkMapper.insert(any(WatermarkStore.class))).thenAnswer(inv -> {
            WatermarkStore w = inv.getArgument(0);
            wmStore.put(w.getWmKey(), w);
            return 1;
        });
        when(watermarkMapper.updateById(any(WatermarkStore.class))).thenAnswer(inv -> {
            WatermarkStore w = inv.getArgument(0);
            wmStore.put(w.getWmKey(), w);
            return 1;
        });
    }

    private void stubMultiTableDemand() {
        when(sourceApi.loadConnConfig("S1")).thenReturn(connConfigWithWatermark());
        when(demandApi.mappings(DEMAND_ID, 1)).thenReturn(List.of(
                new DemandApi.Mapping("title", "title", "STRING", null, null, null, false, "live_t", "标题")));
    }

    private static Map<String, Object> connConfigWithWatermark() {
        Map<String, Object> cfg = new LinkedHashMap<>();
        cfg.put("watermarkField", "id");
        cfg.put("tableWatermarkFields", Map.of("live_t", "id"));
        return cfg;
    }

    private static Map<String, Object> row(String table, long id, String title) {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put(SourceAdapter.RESULT_TABLE_MARKER, table);
        r.put("id", id);
        r.put("title", title);
        return r;
    }

    private static CollectJob job() {
        CollectJob job = new CollectJob();
        job.setJobId(JOB_ID);
        job.setDemandId(DEMAND_ID);
        job.setJobName("任务1");
        return job;
    }

    @Test
    @SuppressWarnings("unchecked")
    void drainsMultiPagesInSingleExecutionWithoutRetrigger() {
        stubMultiTableDemand();

        List<Map<String, Object>> page1 = List.of(row("live_t", 10L, "a"), row("live_t", 11L, "b"));
        List<Map<String, Object>> page2 = List.of(row("live_t", 12L, "c"));
        Deque<List<Map<String, Object>>> pages = new ArrayDeque<>(List.of(page1, page2));
        List<Map<String, Object>> configSnapshots = new ArrayList<>();
        when(adapter.fetch(anyMap(), anyInt())).thenAnswer(inv -> {
            configSnapshots.add(new LinkedHashMap<>((Map<String, Object>) inv.getArgument(0)));
            return pages.isEmpty() ? List.of() : pages.poll();
        });

        CollectExecutor.ExecResult result = executor.execute(job(), "trace-1", BATCH_NO, "手动");

        // 3 行全部落库，水位推进到本轮最大值
        assertEquals(3, result.rowCount());
        assertEquals(3, result.validCount());
        assertEquals("12", result.watermark());
        assertEquals("12", wmStore.get(JOB_ID + "::live_t").getWatermark());

        // 两轮读取：首轮不跳过触发，次轮带 SKIP_TRIGGER 与已推进水位
        assertEquals(2, configSnapshots.size());
        assertFalse(configSnapshots.get(0).containsKey(SourceAdapter.SKIP_TRIGGER));
        assertTrue(Boolean.parseBoolean(String.valueOf(configSnapshots.get(1).get(SourceAdapter.SKIP_TRIGGER))));
        assertEquals("11", configSnapshots.get(1).get("watermarkValue"));
        assertEquals("11", ((Map<String, String>) configSnapshots.get(1).get("watermarks")).get("live_t"));

        // 分轮落库；落库成功后再登记去重 MD5（先写库、后登记）
        InOrder order = inOrder(resultRepository, dedupService);
        order.verify(resultRepository).insertResults(eq("r_d1_live_t"), eq(List.of("c_title")), anyList());
        order.verify(dedupService).register(eq(DEMAND_ID + ":live_t"), anyList(), anyList());
        order.verify(resultRepository).insertResults(eq("r_d1_live_t"), eq(List.of("c_title")), anyList());
        order.verify(dedupService).register(eq(DEMAND_ID + ":live_t"), anyList(), anyList());

        // 建表检查同一次执行内缓存，仅首轮执行一次
        verify(resultTableService, times(1))
                .ensureTable(eq(DEMAND_ID), eq("live_t"), eq("live_t"), anyString(), anyList());
        verify(resultTableService, times(2)).touch(any(ResultTableMeta.class), eq(BATCH_NO), any(LocalDateTime.class), anyInt());
        // 质量评分与 webhook 每次执行只汇总一次
        verify(resultRepository, times(1))
                .insertQualityResult(eq(DEMAND_ID), eq(JOB_ID), eq(BATCH_NO), eq(3), eq(3), eq(0), any(), eq(true));
        verify(webhookService, times(1)).publishResultReady(eq(DEMAND_ID), eq("需求1"), eq(JOB_ID), eq("任务1"),
                eq(BATCH_NO), eq("trace-1"), eq(3), eq(3), eq(0), eq(0), any(), eq(true), any(LocalDateTime.class));
        verify(alertService, never()).raiseEmptyBatch(anyString(), anyString(), anyString());
    }

    @Test
    void stopsWhenWatermarkNotAdvancedEvenIfBatchIsFull() {
        // 无水位字段配置：每轮都返回满批但无法推进水位，必须在首轮后终止，避免死循环
        when(sourceApi.loadConnConfig("S1")).thenReturn(new LinkedHashMap<>());
        when(demandApi.mappings(DEMAND_ID, 1)).thenReturn(List.of(
                new DemandApi.Mapping("title", "title", "STRING", null, null, null, false, "", "标题")));
        ResultTableMeta meta = new ResultTableMeta();
        meta.setMetaId("m-default");
        meta.setDemandId(DEMAND_ID);
        meta.setTableKey("");
        meta.setTableName("r_d1");
        when(resultTableService.ensureTable(eq(DEMAND_ID), eq(""), any(), anyString(), anyList()))
                .thenReturn(meta);
        when(resultTableService.columnsOfMeta(meta))
                .thenReturn(List.of(new ResultTableService.ColumnDef("title", "c_title", "STRING", "标题")));
        Map<String, Object> raw = new LinkedHashMap<>();
        raw.put("title", "a");
        Map<String, Object> raw2 = new LinkedHashMap<>();
        raw2.put("title", "b");
        when(adapter.fetch(anyMap(), anyInt())).thenReturn(List.of(raw, raw2));

        CollectExecutor.ExecResult result = executor.execute(job(), "trace-2", BATCH_NO, "手动");

        verify(adapter, times(1)).fetch(anyMap(), anyInt());
        verify(resultRepository, times(1)).insertResults(anyString(), anyList(), anyList());
        verify(dedupService, times(1)).register(anyString(), anyList(), anyList());
        verify(watermarkMapper, never()).insert(any(WatermarkStore.class));
        verify(watermarkMapper, never()).updateById(any(WatermarkStore.class));
        assertEquals(2, result.rowCount());
        assertTrue(wmStore.isEmpty());
    }

    @Test
    void stopsAtDrainRoundLimit() {
        stubMultiTableDemand();
        ReflectionTestUtils.setField(executor, "maxDrainRounds", 2);

        Deque<List<Map<String, Object>>> pages = new ArrayDeque<>(List.of(
                List.of(row("live_t", 1L, "a"), row("live_t", 2L, "b")),
                List.of(row("live_t", 3L, "c"), row("live_t", 4L, "d")),
                List.of(row("live_t", 5L, "e"), row("live_t", 6L, "f"))));
        when(adapter.fetch(anyMap(), anyInt())).thenAnswer(inv ->
                pages.isEmpty() ? List.of() : pages.poll());

        CollectExecutor.ExecResult result = executor.execute(job(), "trace-3", BATCH_NO, "手动");

        verify(adapter, times(2)).fetch(anyMap(), anyInt());
        assertEquals(4, result.rowCount());
        assertEquals("4", result.watermark());
        assertEquals("4", wmStore.get(JOB_ID + "::live_t").getWatermark());
        verify(resultRepository, times(2)).insertResults(anyString(), anyList(), anyList());
        verify(resultRepository, times(1))
                .insertQualityResult(eq(DEMAND_ID), eq(JOB_ID), eq(BATCH_NO), eq(4), eq(4), eq(0), any(), eq(true));
    }

    @Test
    void duplicateRoundAdvancesWatermarkWithoutInsert() {
        stubMultiTableDemand();

        List<Map<String, Object>> page1 = List.of(row("live_t", 10L, "a"), row("live_t", 11L, "b"));
        List<Map<String, Object>> page2 = List.of(row("live_t", 12L, "c"));
        Deque<List<Map<String, Object>>> pages = new ArrayDeque<>(List.of(page1, page2));
        when(adapter.fetch(anyMap(), anyInt())).thenAnswer(inv ->
                pages.isEmpty() ? List.of() : pages.poll());
        // 首轮全部判重：不写结果、不登记去重，但水位必须推进；次轮 1 行正常落库
        doAnswer(inv -> {
            FieldMappingEngine.TransformResult t = inv.getArgument(1);
            if (t.total() == 2) {
                return new DedupService.DedupResult(List.of(), 2);
            }
            return new DedupService.DedupResult(t.rows(), 0);
        }).when(dedupService).filter(anyString(), any(), any());

        CollectExecutor.ExecResult result = executor.execute(job(), "trace-4", BATCH_NO, "手动");

        assertEquals(1, result.rowCount());
        assertEquals(2, result.duplicateCount());
        assertEquals("12", result.watermark());
        assertEquals("12", wmStore.get(JOB_ID + "::live_t").getWatermark());
        verify(resultRepository, times(1)).insertResults(anyString(), anyList(), anyList());
        verify(dedupService, times(1)).register(eq(DEMAND_ID + ":live_t"), anyList(), anyList());
        verify(resultRepository, times(1))
                .insertQualityResult(eq(DEMAND_ID), eq(JOB_ID), eq(BATCH_NO), eq(1), eq(1), eq(0), any(), eq(true));
    }

    @Test
    void emptyFirstBatchRaisesAlertAndReturnsZero() {
        stubMultiTableDemand();
        when(adapter.fetch(anyMap(), anyInt())).thenReturn(List.of());

        CollectExecutor.ExecResult result = executor.execute(job(), "trace-5", BATCH_NO, "手动");

        assertEquals(0, result.rowCount());
        assertEquals(BigDecimal.valueOf(100), result.qualityScore());
        verify(adapter, times(1)).fetch(anyMap(), anyInt());
        verify(alertService, times(1)).raiseEmptyBatch(eq(JOB_ID), eq(DEMAND_ID), anyString());
        verify(resultRepository, never()).insertResults(anyString(), anyList(), anyList());
        verify(resultRepository, never()).insertQualityResult(anyString(), anyString(), anyString(),
                anyInt(), anyInt(), anyInt(), any(), anyBoolean());
        verify(webhookService, never()).publishResultReady(anyString(), anyString(), anyString(), anyString(),
                anyString(), anyString(), anyInt(), anyInt(), anyInt(), anyInt(), any(), anyBoolean(), any());
    }
}
