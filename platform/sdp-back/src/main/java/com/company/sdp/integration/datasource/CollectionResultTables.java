package com.company.sdp.integration.datasource;

import java.util.List;
import java.util.Map;

/**
 * 数据服务（SERVICE）采集接口 → 采集服务结果库表映射。
 * 触发采集服务并等待任务完成后，平台按增量字段从对应结果表读取新增行，再走平台统一映射/去重/质量/入库流程。
 * 表名与增量字段与 collection_execute_service 各平台模型保持一致。
 */
public final class CollectionResultTables {

    public record ResultTableDef(String table, String name, String incrementalColumn) {
    }

    private static final Map<String, List<ResultTableDef>> BY_ENDPOINT = Map.ofEntries(
            // ---- 飞瓜智投 ----
            Map.entry("/collection/fg/room/data", List.of(
                    new ResultTableDef("fg_live_room_analyze_room", "直播间分析-直播间", "id"),
                    new ResultTableDef("fg_live_room_analyze_console", "直播间分析-诊断指标", "id"),
                    new ResultTableDef("fg_live_room_analyze_portrait", "直播间分析-用户画像", "id"),
                    new ResultTableDef("fg_live_room_analyze_flow", "直播间分析-流量来源", "id"),
                    new ResultTableDef("fg_live_room_analyze_video", "直播间分析-直播视频", "id"),
                    new ResultTableDef("fg_live_room_analyze_reflection", "直播间分析-直播复盘", "id"),
                    new ResultTableDef("fg_live_room_analyze_keywords", "直播间分析-评论关键词", "id")
            )),
            Map.entry("/collection/fg/schedule/data", List.of(
                    new ResultTableDef("fg_live_anchor_schedule", "团队排班", "id")
            )),
            Map.entry("/collection/fg/product/anchor/channel", List.of(
                    new ResultTableDef("fg_live_comprehensive_performance", "综合表现/主播榜", "index_id"),
                    new ResultTableDef("fg_live_account_product", "账号商品", "id"),
                    new ResultTableDef("fg_live_room_info_data", "直播间信息", "id")
            )),

            // ---- 抖店 ----
            Map.entry("/collection/dd/mall/activity/data", List.of(
                    new ResultTableDef("dd_apply_data_product", "活动报名商品", "id"),
                    new ResultTableDef("dd_apply_activity_product", "活动商品明细", "id"),
                    new ResultTableDef("dd_apply_activity_summary", "活动数据汇总", "id")
            )),
            Map.entry("/collection/dd/market/activity/data", List.of(
                    new ResultTableDef("dd_activity_data", "商城活动", "id"),
                    new ResultTableDef("dd_activity_data_product", "商城活动商品", "id")
            )),
            Map.entry("/collection/dd/hot/spot/data", List.of(
                    new ResultTableDef("dd_hot_spot_data", "短视频热点榜", "id")
            )),

            // ---- 精选联盟 ----
            Map.entry("/collection/jxlm/order/data", List.of(
                    new ResultTableDef("dd_order_data_shop", "联盟订单-店铺", "id"),
                    new ResultTableDef("dd_order_data_server", "联盟订单-服务费", "id")
            )),
            Map.entry("/collection/jxlm/order/data/supplement", List.of(
                    new ResultTableDef("dd_order_data_shop", "联盟订单-店铺", "id"),
                    new ResultTableDef("dd_order_data_server", "联盟订单-服务费", "id")
            )),

            // ---- 抖音罗盘 ----
            Map.entry("/collection/lp/product/card", List.of(
                    new ResultTableDef("live_lp_product_card_flow_data", "商品卡流量复盘", "id")
            )),
            Map.entry("/collection/lp/live/room/detail", List.of(
                    new ResultTableDef("live_lp_live_room_data", "直播间列表", "id")
            )),
            Map.entry("/collection/lp/product/live/data", List.of(
                    new ResultTableDef("live_lp_product_card_flow_data", "商品卡流量复盘", "id"),
                    new ResultTableDef("live_lp_live_room_data", "直播间列表", "id")
            )),
            Map.entry("/collection/lp/supplement/product/card", List.of(
                    new ResultTableDef("live_lp_product_card_flow_data", "商品卡流量复盘", "id")
            )),
            Map.entry("/collection/lp/supplement/live/room/detail", List.of(
                    new ResultTableDef("live_lp_live_room_data", "直播间列表", "id")
            )),
            Map.entry("/collection/lp/supplement/product/live/data", List.of(
                    new ResultTableDef("live_lp_product_card_flow_data", "商品卡流量复盘", "id"),
                    new ResultTableDef("live_lp_live_room_data", "直播间列表", "id")
            )),
            Map.entry("/collection/lp/supplement/product/live/data/v1", List.of(
                    new ResultTableDef("live_lp_product_card_flow_data", "商品卡流量复盘", "id"),
                    new ResultTableDef("live_lp_live_room_data", "直播间列表", "id")
            )),

            // ---- 飞瓜数据 ----
            Map.entry("/collection/fgsj/shop/cost/week", List.of(
                    new ResultTableDef("live_fgsj_shop_cost", "小店销售周榜", "id")
            )),
            Map.entry("/collection/fgsj/shop/cost/month", List.of(
                    new ResultTableDef("live_fgsj_shop_cost", "小店销售月榜", "id")
            )),

            // ---- 京东直播 ----
            Map.entry("/collection/jdzb/analyze/data", List.of(
                    new ResultTableDef("live_jdzb_content_live_all", "直播整体数据", "id"),
                    new ResultTableDef("live_jdzb_content_flow_channel", "流量渠道数据", "id")
            )),
            Map.entry("/collection/jdzb/analyze/supplement/data", List.of(
                    new ResultTableDef("live_jdzb_content_live_all", "直播整体数据", "id"),
                    new ResultTableDef("live_jdzb_content_flow_channel", "流量渠道数据", "id")
            )),

            // ---- 拼多多 ----
            Map.entry("/collection/pdd/real/live/data", List.of(
                    new ResultTableDef("live_pdd_stream_real_stats", "直播实时总览", "id"),
                    new ResultTableDef("live_pdd_live_goods_stats", "场次商品明细", "id")
            )),
            Map.entry("/collection/pdd/supplement/real/live", List.of(
                    new ResultTableDef("live_pdd_stream_real_stats", "直播实时总览", "id"),
                    new ResultTableDef("live_pdd_live_goods_stats", "场次商品明细", "id")
            )),

            // ---- 淘宝直播 ----
            Map.entry("/collection/tb/real/live/data", List.of(
                    new ResultTableDef("live_tb_live_real_stats", "淘宝直播数据", "id")
            )),
            Map.entry("/collection/tb/supplement/real/live", List.of(
                    new ResultTableDef("live_tb_live_real_stats", "淘宝直播数据", "id")
            ))
    );

    private CollectionResultTables() {
    }

    public static List<ResultTableDef> tablesFor(String endpoint) {
        if (endpoint == null) {
            return List.of();
        }
        return BY_ENDPOINT.getOrDefault(endpoint, List.of());
    }

    /** 服务状态类接口（/service/status/**）：不产出结果表数据，无需配置结果表映射。 */
    public static boolean isStatusOnly(String endpoint) {
        return endpoint != null && endpoint.startsWith("/service/status");
    }

    public static ResultTableDef find(String endpoint, String table) {
        if (table == null) {
            return null;
        }
        for (ResultTableDef def : tablesFor(endpoint)) {
            if (def.table().equals(table)) {
                return def;
            }
        }
        return null;
    }
}
