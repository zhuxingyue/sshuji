package com.company.sdp.module.worker.domain;

import com.company.sdp.module.m1demand.api.DemandApi;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 字段映射引擎：取值 → 转换（trim/lower/upper/date/md5/substr） → 类型转换 → 校验。
 * 转换规则用 "|" 串联，校验规则用 ";" 串联，例如 transform="trim|lower"，validate="notNull;maxLen:32"。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class FieldMappingEngine {

    private final com.fasterxml.jackson.databind.ObjectMapper objectMapper;

    public TransformResult transform(List<DemandApi.Mapping> mappings, List<Map<String, Object>> rows) {
        List<Row> out = new ArrayList<>(rows.size());
        int validCount = 0;
        for (Map<String, Object> raw : rows) {
            Map<String, Object> data = new LinkedHashMap<>();
            List<String> errors = new ArrayList<>();
            for (DemandApi.Mapping m : mappings) {
                Object value = resolve(raw, m.sourceField());
                value = applyTransforms(value, m.transformRule());
                value = cast(value, m.dataType());
                if (isBlank(value)) {
                    if (StringUtils.hasText(m.defaultValue())) {
                        value = cast(m.defaultValue(), m.dataType());
                    } else if (m.required()) {
                        errors.add(m.resultField() + ":必填为空");
                    }
                } else {
                    errors.addAll(validate(m, value));
                }
                data.put(m.resultField(), value);
            }
            boolean valid = errors.isEmpty();
            if (valid) {
                validCount++;
            }
            out.add(new Row(data, valid, errors));
        }
        return new TransformResult(out, validCount, rows.size() - validCount, rows.size());
    }

    private Object resolve(Map<String, Object> row, String sourceField) {
        if (!StringUtils.hasText(sourceField)) {
            return null;
        }
        if (row.containsKey(sourceField)) {
            return row.get(sourceField);
        }
        // 支持 a.b.c 形式的嵌套路径（API 返回 JSON 对象）
        Object current = row;
        for (String part : sourceField.split("\\.")) {
            if (!(current instanceof Map<?, ?> map)) {
                return null;
            }
            current = map.get(part);
        }
        return current;
    }

    private Object applyTransforms(Object value, String rule) {
        if (value == null || !StringUtils.hasText(rule)) {
            return value;
        }
        String v = String.valueOf(value);
        for (String step : rule.split("\\|")) {
            String r = step.trim();
            if (r.isEmpty()) {
                continue;
            }
            if ("trim".equalsIgnoreCase(r)) {
                v = v.trim();
            } else if ("lower".equalsIgnoreCase(r)) {
                v = v.toLowerCase();
            } else if ("upper".equalsIgnoreCase(r)) {
                v = v.toUpperCase();
            } else if ("md5".equalsIgnoreCase(r)) {
                v = md5(v);
            } else if (r.toLowerCase().startsWith("date:")) {
                v = normalizeDate(v, r.substring(5));
            } else if (r.toLowerCase().startsWith("substr:")) {
                String[] parts = r.substring(7).split(",");
                int start = Integer.parseInt(parts[0].trim());
                int end = parts.length > 1 ? Integer.parseInt(parts[1].trim()) : v.length();
                v = v.substring(Math.min(start, v.length()), Math.min(Math.max(end, start), v.length()));
            }
        }
        return v;
    }

    private String normalizeDate(String value, String pattern) {
        List<DateTimeFormatter> inputs = List.of(DateTimeFormatter.ISO_DATE_TIME,
                DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"),
                DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm:ss"),
                DateTimeFormatter.ofPattern("yyyyMMdd"));
        for (DateTimeFormatter in : inputs) {
            try {
                if (pattern.equalsIgnoreCase("yyyy-MM-dd")) {
                    return LocalDate.parse(value.substring(0, Math.min(10, value.length()))
                            .replace('/', '-')).toString();
                }
                return LocalDateTime.parse(value, in).format(DateTimeFormatter.ofPattern(pattern));
            } catch (Exception ignored) {
                // 尝试下一种格式
            }
        }
        return value;
    }

    private Object cast(Object value, String dataType) {
        if (value == null || !StringUtils.hasText(dataType)) {
            return value;
        }
        String v = String.valueOf(value).trim();
        if (v.isEmpty()) {
            return null;
        }
        try {
            return switch (dataType) {
                // 兼容需求登记前端口径（整数/小数）与引擎口径（整型/浮点）
                case "整型", "整数" -> Long.parseLong(v);
                case "浮点", "小数" -> new BigDecimal(v);
                case "布尔" -> Boolean.parseBoolean(v) || "1".equals(v) || "是".equals(v);
                default -> v;
            };
        } catch (Exception e) {
            log.debug("类型转换失败 value={} type={}", v, dataType);
            return v;
        }
    }

    private List<String> validate(DemandApi.Mapping m, Object value) {
        List<String> errors = new ArrayList<>();
        if (!StringUtils.hasText(m.validateRule())) {
            return errors;
        }
        String v = String.valueOf(value);
        for (String step : m.validateRule().split(";")) {
            String r = step.trim();
            if (r.isEmpty()) {
                continue;
            }
            try {
                if ("notNull".equalsIgnoreCase(r) && isBlank(value)) {
                    errors.add(m.resultField() + ":不能为空");
                } else if (r.toLowerCase().startsWith("regex:")) {
                    String regex = r.substring(6);
                    if (!Pattern.compile(regex).matcher(v).matches()) {
                        errors.add(m.resultField() + ":不符合正则 " + regex);
                    }
                } else if (r.toLowerCase().startsWith("enum:")) {
                    String[] allowed = r.substring(5).split("\\|");
                    boolean hit = false;
                    for (String a : allowed) {
                        if (a.trim().equals(v)) {
                            hit = true;
                            break;
                        }
                    }
                    if (!hit) {
                        errors.add(m.resultField() + ":不在枚举范围");
                    }
                } else if (r.toLowerCase().startsWith("maxlen:")) {
                    int max = Integer.parseInt(r.substring(7).trim());
                    if (v.length() > max) {
                        errors.add(m.resultField() + ":长度超过 " + max);
                    }
                } else if (r.toLowerCase().startsWith("min:")) {
                    BigDecimal min = new BigDecimal(r.substring(4).trim());
                    if (new BigDecimal(v).compareTo(min) < 0) {
                        errors.add(m.resultField() + ":小于最小值 " + min);
                    }
                } else if (r.toLowerCase().startsWith("max:")) {
                    BigDecimal max = new BigDecimal(r.substring(4).trim());
                    if (new BigDecimal(v).compareTo(max) > 0) {
                        errors.add(m.resultField() + ":大于最大值 " + max);
                    }
                }
            } catch (Exception e) {
                errors.add(m.resultField() + ":校验规则非法 " + r);
            }
        }
        return errors;
    }

    private String md5(String v) {
        try {
            MessageDigest md = MessageDigest.getInstance("MD5");
            byte[] digest = md.digest(v.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : digest) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (Exception e) {
            return v;
        }
    }

    private boolean isBlank(Object value) {
        return value == null || String.valueOf(value).trim().isEmpty();
    }

    public record Row(Map<String, Object> data, boolean valid, List<String> errors) {
    }

    public record TransformResult(List<Row> rows, int validCount, int invalidCount, int total) {
    }
}
