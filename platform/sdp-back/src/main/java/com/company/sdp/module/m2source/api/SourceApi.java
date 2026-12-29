package com.company.sdp.module.m2source.api;

import com.company.sdp.integration.datasource.ParamTemplateResolver;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * M2 对外进程内接口（依赖倒置）：屏蔽凭据，只暴露授权校验、Robots 校验结果、运行时配置与绑定参数校验。
 */
public interface SourceApi {

    AuthCheck checkAuthorization(String sourceId);

    /** FR-08 Robots 遵从：读取数据源留存的 robots.txt 校验结果（不发起网络请求）。 */
    RobotsCheck robots(String sourceId);

    Map<String, Object> loadConnConfig(String sourceId);

    /**
     * 迭代五 M4.5：按四层合并（connection < credential 展开 < defaultConfig < 绑定覆盖）
     * 解析运行时配置，仅内存返回；bindingConfig 仅白名单键生效。
     */
    Map<String, Object> resolveRuntimeConfig(String sourceId, Map<String, Object> bindingConfig);

    String sourceType(String sourceId);

    /** 数据源摘要（用于需求绑定展示，不含连接/凭证明文）。 */
    SourceBrief sourceBrief(String sourceId);

    /** 合并后的业务变量定义（类型注册表 + 数据源 default_config.variables）。 */
    List<ParamTemplateResolver.VariableDef> variableDefs(String sourceId);

    /** 校验绑定采集参数：bindingKeys 白名单 + variables 变量定义/必填校验。 */
    void validateBindingConfig(String sourceId, Map<String, Object> bindingConfig);

    /** 解析绑定变量值（默认值 + 绑定值，必填缺失报错）。 */
    Map<String, String> resolveVariables(String sourceId, Map<String, Object> bindingConfig);

    /** 连接级频率约束（rate_limit 每秒请求数 / min_interval 最小间隔秒）。 */
    RateLimitInfo rateLimit(String sourceId);

    record AuthCheck(boolean registered, boolean enabled, boolean hasAuthBasis,
                     String sourceType, String authBasis, String message) {
    }

    /** result 取值：未校验/允许/禁止/不适用；仅「禁止」阻断采集执行。 */
    record RobotsCheck(String result, String robotsUrl, String detail, LocalDateTime checkedTime) {

        public boolean forbidden() {
            return "禁止".equals(result);
        }
    }

    record SourceBrief(String sourceId, String sourceName, String sourceType, boolean enabled) {
    }

    record RateLimitInfo(int rateLimit, int minInterval) {
    }
}
