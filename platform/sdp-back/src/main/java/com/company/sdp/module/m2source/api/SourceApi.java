package com.company.sdp.module.m2source.api;

import java.time.LocalDateTime;
import java.util.Map;

/**
 * M2 对外进程内接口（依赖倒置）：屏蔽凭据，只暴露授权校验、Robots 校验结果与运行时连接配置。
 */
public interface SourceApi {

    AuthCheck checkAuthorization(String sourceId);

    /** FR-08 Robots 遵从：读取数据源留存的 robots.txt 校验结果（不发起网络请求）。 */
    RobotsCheck robots(String sourceId);

    Map<String, Object> loadConnConfig(String sourceId);

    String sourceType(String sourceId);

    record AuthCheck(boolean registered, boolean enabled, boolean hasAuthBasis,
                     String sourceType, String authBasis, String message) {
    }

    /** result 取值：未校验/允许/禁止/不适用；仅「禁止」阻断采集执行。 */
    record RobotsCheck(String result, String robotsUrl, String detail, LocalDateTime checkedTime) {

        public boolean forbidden() {
            return "禁止".equals(result);
        }
    }
}
