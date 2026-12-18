package com.company.sdp.integration.datasource.impl;

import com.company.sdp.integration.datasource.SourceAdapter;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * API 适配器：RestClient + listPath（点号路径）解析结构化列表。
 * conn_config: {url, method, headers{}, body, listPath}
 */
@Component
@RequiredArgsConstructor
public class ApiSourceAdapter implements SourceAdapter {

    private final ObjectMapper objectMapper;

    private final HttpClient client = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(3))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    @Override
    public String type() {
        return "API";
    }

    @Override
    public ProbeResult probe(Map<String, Object> config) {
        long start = System.currentTimeMillis();
        try {
            HttpResponse<String> resp = client.send(request(config), HttpResponse.BodyHandlers.ofString());
            boolean ok = resp.statusCode() < 500;
            return new ProbeResult(ok, System.currentTimeMillis() - start, "HTTP " + resp.statusCode());
        } catch (Exception e) {
            return new ProbeResult(false, System.currentTimeMillis() - start, "请求失败：" + e.getMessage());
        }
    }

    @Override
    public List<Map<String, Object>> fetch(Map<String, Object> config, int maxRows) {
        try {
            HttpResponse<String> resp = client.send(request(config), HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() >= 300) {
                throw new IllegalStateException("接口返回 HTTP " + resp.statusCode());
            }
            JsonNode root = objectMapper.readTree(resp.body());
            JsonNode list = navigate(root, String.valueOf(config.getOrDefault("listPath", "")));
            List<Map<String, Object>> rows = new ArrayList<>();
            if (list == null || list.isNull()) {
                return rows;
            }
            if (list.isArray()) {
                for (JsonNode item : list) {
                    if (rows.size() >= maxRows) {
                        break;
                    }
                    rows.add(toMap(item));
                }
            } else {
                rows.add(toMap(list));
            }
            return rows;
        } catch (Exception e) {
            throw new IllegalStateException("API 采集失败：" + e.getMessage(), e);
        }
    }

    private HttpRequest request(Map<String, Object> config) {
        String url = resolveUrl(config);
        String method = String.valueOf(config.getOrDefault("method", "GET")).toUpperCase();
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(15))
                .header("Accept", "application/json");
        Object headers = config.get("headers");
        if (headers instanceof Map<?, ?> map) {
            map.forEach((k, v) -> builder.header(String.valueOf(k), String.valueOf(v)));
        }
        String body = config.get("body") == null ? null : String.valueOf(config.get("body"));
        HttpRequest.BodyPublisher publisher = body == null
                ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(body);
        builder.method(method, publisher);
        return builder.build();
    }

    /** url 支持完整地址，也支持以 baseUrl 为前缀的相对路径（如 baseUrl=http://host:5600 + url=/api/x）。 */
    private String resolveUrl(Map<String, Object> config) {
        Object raw = config.get("url");
        String url = raw == null ? null : String.valueOf(raw).trim();
        if (!StringUtils.hasText(url) || "null".equals(url)) {
            throw new IllegalArgumentException("API 数据源缺少 url");
        }
        if (url.matches("^[a-zA-Z][a-zA-Z0-9+.-]*://.*")) {
            return url;
        }
        Object base = config.get("baseUrl");
        String prefix = base == null ? null : String.valueOf(base).trim();
        if (StringUtils.hasText(prefix) && !"null".equals(prefix)) {
            String left = prefix.endsWith("/") ? prefix.substring(0, prefix.length() - 1) : prefix;
            String right = url.startsWith("/") ? url : "/" + url;
            return left + right;
        }
        throw new IllegalArgumentException("API 数据源 url 不是完整地址，且未配置 baseUrl：" + url);
    }

    private JsonNode navigate(JsonNode root, String path) {
        if (!StringUtils.hasText(path)) {
            return root;
        }
        JsonNode node = root;
        for (String part : path.split("\\.")) {
            if (node == null || node.isNull()) {
                return null;
            }
            node = node.get(part);
        }
        return node;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> toMap(JsonNode node) {
        if (node.isObject()) {
            return objectMapper.convertValue(node, LinkedHashMap.class);
        }
        Map<String, Object> single = new LinkedHashMap<>();
        single.put("value", node.isValueNode() ? node.asText() : node.toString());
        return single;
    }
}
