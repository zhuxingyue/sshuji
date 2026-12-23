package com.company.sdp.module.worker.domain;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;

/**
 * 三段式结果去重：进程内本批去重 → 业务库 result_dedup 跨批去重 → 结果库 idx_md5 兜底。
 * MD5 基于规范化 JSON（键排序）计算，字段顺序变化不影响判重。
 */
@Slf4j
@Component
public class DedupService {

    private final JdbcTemplate bizJdbc;
    private final ObjectMapper objectMapper;

    public DedupService(@Qualifier("bizJdbcTemplate") JdbcTemplate bizJdbc, ObjectMapper objectMapper) {
        this.bizJdbc = bizJdbc;
        this.objectMapper = objectMapper;
    }

    public DedupResult filter(String demandId, FieldMappingEngine.TransformResult transformed) {
        List<String> md5s = transformed.rows().stream().map(r -> canonicalMd5(r.data())).toList();
        Set<String> seen = new HashSet<>();
        Set<String> existed = loadExisting(demandId, md5s);
        List<FieldMappingEngine.Row> kept = new ArrayList<>();
        int duplicate = 0;
        for (int i = 0; i < transformed.rows().size(); i++) {
            String md5 = md5s.get(i);
            if (!seen.add(md5) || existed.contains(md5)) {
                duplicate++;
                continue;
            }
            kept.add(transformed.rows().get(i));
        }
        return new DedupResult(kept, duplicate);
    }

    /**
     * 结果落库成功后登记已处理 MD5。
     * 不在 filter 内预先登记：落库失败重试时，预登记的 MD5 会让整批数据被判重跳过而丢数据。
     */
    public void register(String demandId, List<FieldMappingEngine.Row> rows) {
        if (rows == null || rows.isEmpty()) {
            return;
        }
        registerMd5(demandId, rows.stream().map(r -> canonicalMd5(r.data())).toList());
    }

    public String canonicalMd5(Map<String, Object> data) {
        try {
            Map<String, Object> sorted = new TreeMap<>(Comparator.naturalOrder());
            sorted.putAll(data);
            String canonical = objectMapper.writeValueAsString(sorted);
            MessageDigest md = MessageDigest.getInstance("MD5");
            byte[] digest = md.digest(canonical.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : digest) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException("结果 MD5 计算失败", e);
        }
    }

    private Set<String> loadExisting(String demandId, List<String> md5s) {
        if (md5s.isEmpty()) {
            return Set.of();
        }
        Set<String> result = new HashSet<>();
        int chunk = 500;
        for (int i = 0; i < md5s.size(); i += chunk) {
            List<String> part = md5s.subList(i, Math.min(i + chunk, md5s.size()));
            String placeholders = part.stream().map(x -> "?").collect(Collectors.joining(","));
            List<Object> args = new ArrayList<>();
            args.add(demandId);
            args.addAll(part);
            result.addAll(bizJdbc.queryForList(
                    "SELECT data_md5 FROM result_dedup WHERE demand_id=? AND data_md5 IN (" + placeholders + ")",
                    String.class, args.toArray()));
        }
        return result;
    }

    private void registerMd5(String demandId, List<String> md5s) {
        if (md5s.isEmpty()) {
            return;
        }
        int chunk = 500;
        for (int i = 0; i < md5s.size(); i += chunk) {
            List<String> part = md5s.subList(i, Math.min(i + chunk, md5s.size()));
            bizJdbc.batchUpdate("INSERT IGNORE INTO result_dedup(demand_id, data_md5) VALUES(?,?)",
                    part.stream().map(m -> new Object[]{demandId, m}).toList());
        }
    }

    public record DedupResult(List<FieldMappingEngine.Row> rows, int duplicateCount) {
    }
}
