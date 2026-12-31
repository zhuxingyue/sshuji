package com.company.sdp.module.worker.domain;

import com.company.sdp.module.m1demand.api.DemandApi;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

/**
 * 去重指纹稳定口径：目标字段（业务口径）改名不影响 MD5；
 * 源字段等于历史目标字段时与旧口径完全一致，历史 result_dedup / data_md5 继续有效。
 */
class DedupServiceStableMd5Test {

    private final DedupService dedup = new DedupService(null, new ObjectMapper());

    private static DemandApi.Mapping mapping(String resultField, String sourceField) {
        return new DemandApi.Mapping(resultField, sourceField, "字符串", null, null, null, false, "t1", resultField);
    }

    @Test
    void 源字段等于旧目标字段时与历史口径一致() {
        List<DemandApi.Mapping> mappings = List.of(mapping("room_id", "room_id"), mapping("uid", "uid"));
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("room_id", "123");
        data.put("uid", 456L);

        assertEquals(dedup.canonicalMd5(data), dedup.stableMd5(data, mappings));
    }

    @Test
    void 空值字段同样与历史口径一致() {
        List<DemandApi.Mapping> mappings = List.of(mapping("a", "a"), mapping("b", "b"));
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("a", null);
        data.put("b", "x");

        assertEquals(dedup.canonicalMd5(data), dedup.stableMd5(data, mappings));
    }

    @Test
    void 目标字段改名不影响指纹() {
        Map<String, Object> before = new LinkedHashMap<>();
        before.put("room_id", "123");
        before.put("uid", 456L);
        String legacy = dedup.stableMd5(before, List.of(mapping("room_id", "room_id"), mapping("uid", "uid")));

        Map<String, Object> after = new LinkedHashMap<>();
        after.put("直播间ID", "123");
        after.put("账号UID", 456L);
        String renamed = dedup.stableMd5(after, List.of(mapping("直播间ID", "room_id"), mapping("账号UID", "uid")));

        assertEquals(legacy, renamed);
    }

    @Test
    void 同表源字段重复时保留全部字段() {
        Map<String, Object> both = new LinkedHashMap<>();
        both.put("店铺id（uid）", "1");
        both.put("店铺id（shopId）", "2");
        String withBoth = dedup.stableMd5(both,
                List.of(mapping("店铺id（uid）", "uid"), mapping("店铺id（shopId）", "uid")));

        Map<String, Object> single = new LinkedHashMap<>();
        single.put("店铺id（uid）", "1");
        String withSingle = dedup.stableMd5(single, List.of(mapping("店铺id（uid）", "uid")));

        assertNotEquals(withSingle, withBoth);
    }

    @Test
    void 无映射时回退原样口径() {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("a", "1");

        assertEquals(dedup.canonicalMd5(data), dedup.stableMd5(data, null));
    }
}
