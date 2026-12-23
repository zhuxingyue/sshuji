package com.company.sdp.module.worker.application;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CollectExecutorWatermarkTest {

    @Test
    void numericWatermarkComparesByValueNotLexicographically() {
        // ids 10..711 与 99：旧实现按字符串比较会把最大值错算成 "99"
        List<Map<String, Object>> rows = List.of(
                Map.of("id", 10),
                Map.of("id", 99),
                Map.of("id", 100),
                Map.of("id", 711));
        assertEquals("711", CollectExecutor.resolveWatermark("id", rows));
        assertTrue(CollectExecutor.compareWatermark("711", "99") > 0);
        assertTrue(CollectExecutor.compareWatermark("9", "10") < 0);
        assertEquals(0, CollectExecutor.compareWatermark("009", "9"));
    }

    @Test
    void datetimeWatermarkStillComparesAsString() {
        List<Map<String, Object>> rows = List.of(
                Map.of("updated_at", "2026-12-22T09:00:00"),
                Map.of("updated_at", "2026-12-23T10:40:39"),
                Map.of("updated_at", "2026-12-19T18:00:00"));
        assertEquals("2026-12-23 10:40:39", CollectExecutor.resolveWatermark("updated_at", rows));
    }

    @Test
    void missingFieldOrRowsReturnsNull() {
        assertNull(CollectExecutor.resolveWatermark("id", List.of()));
        assertNull(CollectExecutor.resolveWatermark("", List.of(Map.of("id", 1))));
        assertNull(CollectExecutor.resolveWatermark("id", List.of(Map.of("other", 1))));
    }
}
