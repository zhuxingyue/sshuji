package com.company.sdp.module.m2source.application;

import com.company.sdp.common.BizException;
import com.company.sdp.module.m2source.application.CollectionServiceNodeService.NodeCandidate;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class CollectionServiceNodeServiceTest {

    @Test
    void normalizeBaseUrlTrimsTrailingSlashAndRejectsInvalid() {
        assertEquals("http://10.0.0.1:5600", CollectionServiceNodeService.normalizeBaseUrlQuiet(" http://10.0.0.1:5600/ "));
        assertEquals("https://svc.example.com", CollectionServiceNodeService.normalizeBaseUrlQuiet("https://svc.example.com///"));
        assertNull(CollectionServiceNodeService.normalizeBaseUrlQuiet("10.0.0.1:5600"));
        assertNull(CollectionServiceNodeService.normalizeBaseUrlQuiet("ftp://10.0.0.1"));
        assertNull(CollectionServiceNodeService.normalizeBaseUrlQuiet("  "));
        assertEquals("http://10.0.0.2:5601", CollectionServiceNodeService.normalizeBaseUrl("http://10.0.0.2:5601/"));
        assertThrows(BizException.class, () -> CollectionServiceNodeService.normalizeBaseUrl("bad-url"));
    }

    @Test
    void weightedOrderRotatesByWeightIntervalAndKeepsFailoverTail() {
        NodeCandidate a = new NodeCandidate("n1", "节点一", "http://10.0.0.1:5600", 100, Boolean.TRUE);
        NodeCandidate b = new NodeCandidate("n2", "节点二", "http://10.0.0.2:5600", 300, Boolean.TRUE);
        List<NodeCandidate> candidates = List.of(a, b);

        // total = 400：序号 0~99 首选 a，100~399 首选 b
        assertEquals("n1", CollectionServiceNodeService.weightedOrder(candidates, 0).get(0).nodeId());
        assertEquals("n2", CollectionServiceNodeService.weightedOrder(candidates, 99).get(1).nodeId());
        assertEquals("n2", CollectionServiceNodeService.weightedOrder(candidates, 100).get(0).nodeId());
        assertEquals("n1", CollectionServiceNodeService.weightedOrder(candidates, 399).get(1).nodeId());
        // 序号回绕，负数按取模处理
        assertEquals("n2", CollectionServiceNodeService.weightedOrder(candidates, 500).get(0).nodeId());
        assertEquals("n2", CollectionServiceNodeService.weightedOrder(candidates, -1).get(0).nodeId());
    }

    @Test
    void weightedOrderHandlesSingleEmptyAndNullWeight() {
        NodeCandidate a = new NodeCandidate("n1", "节点一", "http://10.0.0.1:5600", null, null);
        assertEquals(1, CollectionServiceNodeService.weightedOrder(List.of(a), 5).size());
        assertEquals(0, CollectionServiceNodeService.weightedOrder(List.of(), 0).size());
        assertEquals("n1", CollectionServiceNodeService.weightedOrder(List.of(a), 0).get(0).nodeId());

        NodeCandidate zero = new NodeCandidate("n2", "节点二", "http://10.0.0.2:5600", 0, null);
        NodeCandidate high = new NodeCandidate("n3", "节点三", "http://10.0.0.3:5600", 200, null);
        List<NodeCandidate> ordered = CollectionServiceNodeService.weightedOrder(List.of(zero, high), 150);
        // 数量少权重按 100 处理，total=300，序号 150 落在 high 区间
        assertEquals("n3", ordered.get(0).nodeId());
        assertEquals("n2", ordered.get(1).nodeId());
    }
}
