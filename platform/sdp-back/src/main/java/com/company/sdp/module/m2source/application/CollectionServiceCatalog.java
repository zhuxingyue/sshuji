package com.company.sdp.module.m2source.application;

import com.company.sdp.integration.datasource.CollectionResultTables;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 数据服务（SERVICE）对接的采集执行服务（collection_execute_service）接口目录。
 * 前后端共用同一份平台/接口定义，避免前端硬编码与服务端路由漂移。
 */
@Component
public class CollectionServiceCatalog {

    @Value("${sdp.collection-service.base-url:http://127.0.0.1:5600}")
    private String defaultBaseUrl;

    public Map<String, Object> catalog() {
        Map<String, Object> vo = new LinkedHashMap<>();
        vo.put("defaultBaseUrl", defaultBaseUrl);
        vo.put("platforms", platforms());
        return vo;
    }

    private List<PlatformDef> platforms() {
        return List.of(
                new PlatformDef("feigua", "飞瓜智投", "抖音直播经营分析数据（飞瓜智投）",
                        List.of(
                                action("room/data", "直播间数据采集", "/collection/fg/room/data", "/collection/fg/room/data/status",
                                        "采集飞瓜智投直播间数据", List.of()),
                                action("schedule/data", "团队排班数据采集", "/collection/fg/schedule/data", "/collection/fg/room/data/status",
                                        "采集飞瓜智投团队排班数据", List.of()),
                                action("product/anchor/channel", "商品/主播/渠道采集", "/collection/fg/product/anchor/channel", "/collection/fg/room/data/status",
                                        "采集飞瓜商品、主播、渠道数据", List.of())
                        )),
                new PlatformDef("doudian", "抖店", "抖店商城活动/营销工具/热点榜数据",
                        List.of(
                                action("mall/activity/data", "商城运营活动采集", "/collection/dd/mall/activity/data", "/collection/dd/activity/data/status",
                                        "采集抖店商城运营活动数据",
                                        List.of(param("shops", "店铺白名单", "多个店铺名逗号分隔，留空采集全部", false))),
                                action("market/activity/data", "营销工具活动采集", "/collection/dd/market/activity/data", "/collection/dd/activity/data/status",
                                        "采集抖店营销工具活动数据",
                                        List.of(param("shops", "店铺白名单", "多个店铺名逗号分隔，留空采集全部", false))),
                                action("hot/spot/data", "短视频热点榜采集", "/collection/dd/hot/spot/data", "/collection/dd/activity/data/status",
                                        "采集抖店短视频热点榜数据", List.of())
                        )),
                new PlatformDef("jxlm", "精选联盟", "精选联盟订单与团长服务费数据（支持按店铺补采）",
                        List.of(
                                action("order/data", "联盟订单采集", "/collection/jxlm/order/data", "/collection/jxlm/order/data/status",
                                        "采集精选联盟订单数据", List.of()),
                                action("order/data/supplement", "联盟订单补采", "/collection/jxlm/order/data/supplement", "/collection/jxlm/order/data/status",
                                        "按店铺白名单补采精选联盟订单数据",
                                        List.of(param("shops", "店铺白名单", "多个店铺名逗号分隔，留空补采全部", false)))
                        )),
                new PlatformDef("luopan", "抖音罗盘", "抖音罗盘商品卡/直播间数据及历史补采",
                        List.of(
                                action("product/card", "商品卡流量复盘", "/collection/lp/product/card", "/collection/lp/luoPan/data/status",
                                        "采集罗盘商品卡流量复盘数据", List.of()),
                                action("live/room/detail", "直播间列表采集", "/collection/lp/live/room/detail", "/collection/lp/luoPan/data/status",
                                        "采集罗盘直播间列表数据", List.of()),
                                action("product/live/data", "商品+直播间采集", "/collection/lp/product/live/data", "/collection/lp/luoPan/data/status",
                                        "同一店铺一次采集商品卡与直播间数据", List.of()),
                                action("supplement/product/card", "补采商品卡数据", "/collection/lp/supplement/product/card", "/collection/lp/luoPan/data/status",
                                        "按店铺/日期区间补采商品卡数据",
                                        List.of(param("shops", "店铺白名单", "多个店铺名逗号分隔", false),
                                                param("date", "日期", "YYYY/MM/DD", false),
                                                param("begin_date", "开始日期", "YYYY/MM/DD", false),
                                                param("end_date", "结束日期", "YYYY/MM/DD", false))),
                                action("supplement/live/room/detail", "补采直播间数据", "/collection/lp/supplement/live/room/detail", "/collection/lp/luoPan/data/status",
                                        "按店铺/日期区间补采直播间数据",
                                        List.of(param("shops", "店铺白名单", "多个店铺名逗号分隔", false),
                                                param("date", "日期", "YYYY/MM/DD", false),
                                                param("begin_date", "开始日期", "YYYY/MM/DD", false),
                                                param("end_date", "结束日期", "YYYY/MM/DD", false))),
                                action("supplement/product/live/data", "补采商品+直播数据", "/collection/lp/supplement/product/live/data", "/collection/lp/luoPan/data/status",
                                        "按店铺/日期区间补采商品卡与直播间数据",
                                        List.of(param("shops", "店铺白名单", "多个店铺名逗号分隔", false),
                                                param("date", "日期", "YYYY/MM/DD", false),
                                                param("begin_date", "开始日期", "YYYY/MM/DD", false),
                                                param("end_date", "结束日期", "YYYY/MM/DD", false))),
                                action("supplement/product/live/data/v1", "按天区间补采", "/collection/lp/supplement/product/live/data/v1", "/collection/lp/luoPan/data/status",
                                        "按开始/结束日期逐天补采商品卡与直播间数据",
                                        List.of(param("shops", "店铺白名单", "多个店铺名逗号分隔", false),
                                                param("start", "开始日期", "YYYY/MM/DD", false),
                                                param("end", "结束日期", "YYYY/MM/DD", false)))
                        )),
                new PlatformDef("feiguashuju", "飞瓜数据", "行业榜单数据（小店销售榜）",
                        List.of(
                                action("shop/cost/week", "小店销售周榜", "/collection/fgsj/shop/cost/week", "/collection/fgsj/data/status",
                                        "采集飞瓜数据小店销售周榜", List.of()),
                                action("shop/cost/month", "小店销售月榜", "/collection/fgsj/shop/cost/month", "/collection/fgsj/data/status",
                                        "采集飞瓜数据小店销售月榜", List.of())
                        )),
                new PlatformDef("jingdong", "京东直播", "京东直播内容分析与流量渠道数据",
                        List.of(
                                action("analyze/data", "直播内容分析采集", "/collection/jdzb/analyze/data", "/collection/jdzb/data/status",
                                        "采集京东直播内容分析数据", List.of()),
                                action("analyze/supplement/data", "直播内容分析补采", "/collection/jdzb/analyze/supplement/data", "/collection/jdzb/data/status",
                                        "按日期逐天补采京东直播数据（需填开始日期）",
                                        List.of(param("users", "店铺名称关键词", "按店铺名称包含匹配，留空采集全部", false),
                                                param("start", "开始日期", "YYYY-MM-DD", true),
                                                param("end", "结束日期", "YYYY-MM-DD，留空补到当天", false)))
                        )),
                new PlatformDef("pinduoduo", "拼多多", "拼多多直播数据（总览 + 场次商品明细）",
                        List.of(
                                action("real/live/data", "直播数据采集", "/collection/pdd/real/live/data", "/collection/pdd/data/status",
                                        "采集拼多多直播总览与场次商品数据", List.of()),
                                action("supplement/real/live", "直播数据补采", "/collection/pdd/supplement/real/live", "/collection/pdd/data/status",
                                        "按账号与日期区间补采拼多多直播数据",
                                        List.of(param("accounts", "账号白名单", "多个账号逗号分隔", false),
                                                param("start", "开始日期", "YYYY-MM-DD", false),
                                                param("end", "结束日期", "YYYY-MM-DD", false)))
                        )),
                new PlatformDef("taobao", "淘宝直播", "淘宝直播达人榜/内容分析数据",
                        List.of(
                                action("real/live/data", "直播数据采集", "/collection/tb/real/live/data", "/collection/tb/data/status",
                                        "采集淘宝直播达人与内容分析数据", List.of()),
                                action("supplement/real/live", "直播数据补采", "/collection/tb/supplement/real/live", "/collection/tb/data/status",
                                        "按账号与日期区间补采淘宝直播数据",
                                        List.of(param("accounts", "账号白名单", "多个账号逗号分隔", false),
                                                param("start", "开始日期", "YYYY-MM-DD", false),
                                                param("end", "结束日期", "YYYY-MM-DD", false)))
                        )),
                new PlatformDef("collectionService", "采集服务状态", "采集执行服务自身存活与运行状态接口（collectionService，不产出业务数据）",
                        List.of(
                                action("is/running", "服务存活检查", "/service/status/is/running", "/service/status/data/status",
                                        "提交一次空任务判断采集服务是否存活/空闲（code=0 表示服务可用）", List.of()),
                                action("data/status", "运行状态查询", "/service/status/data/status", "/service/status/data/status",
                                        "查询 collectionService 任务是否运行中及最近起止时间", List.of())
                        ))
        );
    }

    private ActionDef action(String action, String name, String endpoint, String statusPath,
                             String description, List<ParamDef> params) {
        return new ActionDef(action, name, endpoint, statusPath, description, params,
                CollectionResultTables.tablesFor(endpoint));
    }

    private ParamDef param(String name, String label, String placeholder, boolean required) {
        return new ParamDef(name, label, placeholder, required);
    }

    public record PlatformDef(String platform, String name, String description, List<ActionDef> actions) {
    }

    public record ActionDef(String action, String name, String endpoint, String statusPath,
                            String description, List<ParamDef> params,
                            List<CollectionResultTables.ResultTableDef> resultTables) {
    }

    public record ParamDef(String name, String label, String placeholder, boolean required) {
    }
}
