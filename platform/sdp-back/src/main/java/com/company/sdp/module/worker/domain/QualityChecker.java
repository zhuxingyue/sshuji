package com.company.sdp.module.worker.domain;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;

/**
 * 质量评分（MVP 口径）：批次通过率 = 校验通过行 / 总行数 × 100，低于阈值则批次不通过并告警。
 */
@Component
public class QualityChecker {

    private final BigDecimal passThreshold;

    public QualityChecker(@Value("${sdp.worker.quality-threshold:90}") BigDecimal passThreshold) {
        this.passThreshold = passThreshold;
    }

    public QualityOutcome evaluate(FieldMappingEngine.TransformResult transformed) {
        int total = transformed.total();
        int pass = transformed.validCount();
        return score(total, pass);
    }

    /** 对去重后的新增行评分：统计口径与实际落库行保持一致。 */
    public QualityOutcome evaluate(List<FieldMappingEngine.Row> rows) {
        int total = rows.size();
        int pass = (int) rows.stream().filter(FieldMappingEngine.Row::valid).count();
        return score(total, pass);
    }

    /** 按累计的落库行数与校验通过行数评分（多轮排空不保留全量行明细）。 */
    public QualityOutcome evaluateCounts(int total, int pass) {
        return score(total, Math.min(Math.max(pass, 0), Math.max(total, 0)));
    }

    private QualityOutcome score(int total, int pass) {
        BigDecimal score = total == 0
                ? BigDecimal.valueOf(100)
                : BigDecimal.valueOf(pass * 100.0 / total).setScale(2, RoundingMode.HALF_UP);
        boolean passed = score.compareTo(passThreshold) >= 0;
        return new QualityOutcome(total, pass, total - pass, score, passed);
    }

    public record QualityOutcome(int total, int pass, int fail, BigDecimal score, boolean passed) {
    }
}
