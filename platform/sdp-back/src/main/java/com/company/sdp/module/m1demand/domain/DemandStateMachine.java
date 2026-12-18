package com.company.sdp.module.m1demand.domain;

import com.company.sdp.common.BizException;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 需求状态机（业务主线）：待审核 → 开发中 → 采集中 → 已完成 → 已归档。
 * <ul>
 *   <li>待审核：提交成功，未审核</li>
 *   <li>已驳回：审核不通过，可编辑后重新提交</li>
 *   <li>开发中：审核通过，未关联数据源</li>
 *   <li>采集中：已关联数据源，未关联任务</li>
 *   <li>已完成：已关联数据源与任务</li>
 *   <li>已归档：只读终态</li>
 * </ul>
 * 除提交/驳回/归档外，开发中/采集中/已完成由「数据源 + 任务」关联关系派生。
 * 非法流转统一抛 40901。
 */
public final class DemandStateMachine {

    public static final String PENDING = "待审核";
    public static final String REJECTED = "已驳回";
    public static final String DEVELOPING = "开发中";
    public static final String COLLECTING = "采集中";
    public static final String DONE = "已完成";
    public static final String ARCHIVED = "已归档";

    public static final String SUBMIT = "submit";
    public static final String APPROVE = "approve";
    public static final String REJECT = "reject";
    public static final String BIND_SOURCE = "bind_source";
    public static final String CREATE_JOB = "create_job";
    public static final String CHANGE = "change";
    public static final String ARCHIVE = "archive";

    private static final Map<String, Map<String, String>> TRANSITIONS = Map.of(
            PENDING, Map.of(APPROVE, DEVELOPING, REJECT, REJECTED, SUBMIT, PENDING),
            REJECTED, Map.of(SUBMIT, PENDING),
            DEVELOPING, Map.of(SUBMIT, PENDING, BIND_SOURCE, COLLECTING),
            COLLECTING, Map.of(CREATE_JOB, DONE, CHANGE, COLLECTING),
            DONE, Map.of(CHANGE, DONE, ARCHIVE, ARCHIVED)
    );

    private DemandStateMachine() {
    }

    public static String next(String current, String action) {
        Map<String, String> actions = TRANSITIONS.getOrDefault(current, Map.of());
        String target = actions.get(action);
        if (target == null) {
            throw BizException.conflict("非法状态流转：" + current + " --" + action + "--> ?");
        }
        return target;
    }

    public static boolean can(String current, String action) {
        return TRANSITIONS.getOrDefault(current, Map.of()).containsKey(action);
    }

    public static Set<String> actionsOf(String current) {
        return TRANSITIONS.getOrDefault(current, Map.of()).keySet();
    }

    /** 审核通过 / 关联关系变化后的状态派生：无数据源=开发中，有源无任务=采集中，有源有任务=已完成。 */
    public static String progressStatus(boolean hasSource, boolean hasJob) {
        if (!hasSource) {
            return DEVELOPING;
        }
        return hasJob ? DONE : COLLECTING;
    }

    public static boolean isInProgress(String status) {
        return List.of(DEVELOPING, COLLECTING, DONE).contains(status);
    }

    public static List<String> all() {
        return List.of(PENDING, REJECTED, DEVELOPING, COLLECTING, DONE, ARCHIVED);
    }
}
