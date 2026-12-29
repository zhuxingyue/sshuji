package com.company.sdp.integration.datasource;

import com.company.sdp.common.BizException;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ParamTemplateResolverTest {

    private final ParamTemplateResolver resolver = new ParamTemplateResolver();

    @Test
    void templateAllowsSystemVarsButBusinessVarDefinitionDoesNot() {
        assertDoesNotThrow(() -> resolver.validateName("tenant"));

        BizException systemVar = assertThrows(BizException.class, () -> resolver.validateName("now"));
        assertTrue(systemVar.getMessage().contains("系统变量"));

        BizException forbidden = assertThrows(BizException.class, () -> resolver.validateName("password"));
        assertTrue(forbidden.getMessage().contains("凭证键"));

        Map<String, Object> raw = new LinkedHashMap<>();
        raw.put("url", "/api/${tenant}/${page}/orders");
        raw.put("headers", Map.of("X-Tenant", "${tenant}", "X-Opt", "${optVar:fallback-opt}"));
        raw.put("queryParams", Map.of("keyword", "${kw}", "page", "${page}", "batch", "${batchNo}"));
        raw.put("variables", Map.of("tenant", "acme"));

        Map<String, Object> config = resolver.resolveConfig("API", raw,
                Map.of("tenant", "acme", "kw", "a b&c=d"),
                resolver.systemVars(null, null, "B1", 100, 1, null));

        assertEquals("/api/acme/1/orders", config.get("url"));
        assertFalse(config.containsKey("variables"));
        @SuppressWarnings("unchecked")
        Map<String, Object> headers = (Map<String, Object>) config.get("headers");
        assertEquals("acme", headers.get("X-Tenant"));
        assertEquals("fallback-opt", headers.get("X-Opt"));
        @SuppressWarnings("unchecked")
        Map<String, Object> query = (Map<String, Object>) config.get("queryParams");
        assertEquals("a b&c=d", query.get("keyword"));
        assertEquals("1", query.get("page"));
        assertEquals("B1", query.get("batch"));
    }

    @Test
    void templateStillRejectsForbiddenCredentialReference() {
        Map<String, Object> raw = new LinkedHashMap<>();
        raw.put("url", "/api/${password}/orders");
        BizException e = assertThrows(BizException.class, () -> resolver.resolveConfig("API", raw,
                Map.of(), resolver.systemVars(null, null, null, null, 1, null)));
        assertTrue(e.getMessage().contains("凭证键") || e.getMessage().contains("禁止"));
    }

    @Test
    void dbTemplateParameterizesValuesAndValidatesIdentifiers() {
        Map<String, Object> raw = new LinkedHashMap<>();
        raw.put("sql", "SELECT id FROM sys_user WHERE username = '${loginName}' LIMIT 1");
        raw.put("table", "t_${tbl}");

        Map<String, Object> config = resolver.resolveConfig("DB", raw,
                Map.of("loginName", "admin' OR '1'='1", "tbl", "user"),
                resolver.systemVars(null, null, null, null, 1, null));

        assertEquals("SELECT id FROM sys_user WHERE username = ? LIMIT 1", config.get("sql"));
        assertEquals(List.of("admin' OR '1'='1"), config.get("__sdp_sql_params"));
        assertEquals("t_user", config.get("table"));

        Map<String, Object> bad = new LinkedHashMap<>();
        bad.put("table", "t_${tbl}");
        BizException e = assertThrows(BizException.class, () -> resolver.resolveConfig("DB", bad,
                Map.of("tbl", "user;drop"), resolver.systemVars(null, null, null, null, 1, null)));
        assertTrue(e.getMessage().contains("标识符"));
    }

    @Test
    void pathTemplateRejectsTraversalValue() {
        Map<String, Object> raw = new LinkedHashMap<>();
        raw.put("path", "${fileVar}.csv");
        BizException e = assertThrows(BizException.class, () -> resolver.resolveConfig("FILE", raw,
                Map.of("fileVar", "../secret"), resolver.systemVars(null, null, null, null, 1, null)));
        assertTrue(e.getMessage().contains("非法路径字符"));
    }
}
