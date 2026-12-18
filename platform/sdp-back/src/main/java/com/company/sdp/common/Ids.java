package com.company.sdp.common;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * ID 生成：demand_id/job_id 走业务串（可读、便于追溯），result/log 走数据库自增。
 */
public final class Ids {

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("yyyyMMdd");
    private static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyyMMddHHmmssSSS");
    private static final AtomicInteger SEQ = new AtomicInteger(0);

    private Ids() {
    }

    public static String demandId() {
        return "D" + LocalDate.now().format(DAY) + random(6);
    }

    public static String jobId() {
        return "J" + LocalDate.now().format(DAY) + random(6);
    }

    public static String sourceId() {
        return "S" + LocalDate.now().format(DAY) + random(6);
    }

    public static String mappingId() {
        return "M" + LocalDate.now().format(DAY) + random(8);
    }

    public static String traceId() {
        return "T" + LocalDateTime.now().format(TS) + String.format("%03d", SEQ.incrementAndGet() % 1000);
    }

    public static String batchNo(String jobId) {
        return "B" + LocalDateTime.now().format(TS) + "-"
                + (jobId.length() > 6 ? jobId.substring(jobId.length() - 6) : jobId);
    }

    public static String id(String prefix) {
        return prefix + LocalDate.now().format(DAY) + random(8);
    }

    private static String random(int len) {
        StringBuilder sb = new StringBuilder(len);
        for (int i = 0; i < len; i++) {
            sb.append(ThreadLocalRandom.current().nextInt(10));
        }
        return sb.toString();
    }
}
