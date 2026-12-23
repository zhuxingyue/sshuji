package com.company.sdp.module.m2source.application;

import com.company.sdp.integration.datasource.CollectionResultTables;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CollectionServiceCatalogTest {

    @Test
    @SuppressWarnings("unchecked")
    void catalogActionsAllHaveResultTablesAndIncludeJxlmSupplement() {
        CollectionServiceCatalog catalog = new CollectionServiceCatalog();
        List<CollectionServiceCatalog.PlatformDef> platforms =
                (List<CollectionServiceCatalog.PlatformDef>) catalog.catalog().get("platforms");

        boolean foundJxlmSupplement = false;
        boolean foundCollectionService = false;
        for (CollectionServiceCatalog.PlatformDef platform : platforms) {
            for (CollectionServiceCatalog.ActionDef action : platform.actions()) {
                if (CollectionResultTables.isStatusOnly(action.endpoint())) {
                    if ("collectionService".equals(platform.platform())) {
                        foundCollectionService = true;
                        assertTrue(action.resultTables().isEmpty(), "状态类接口不应配置结果表：" + action.endpoint());
                    }
                } else {
                    assertFalse(action.resultTables().isEmpty(), "接口缺少结果表映射：" + action.endpoint());
                    assertFalse(CollectionResultTables.tablesFor(action.endpoint()).isEmpty(),
                            "CollectionResultTables 缺少接口：" + action.endpoint());
                }
                if ("/collection/jxlm/order/data/supplement".equals(action.endpoint())) {
                    foundJxlmSupplement = true;
                    assertTrue(action.params().stream().anyMatch(p -> "shops".equals(p.name())));
                    assertTrue(action.statusPath().equals("/collection/jxlm/order/data/status"));
                }
            }
        }
        assertTrue(foundJxlmSupplement, "缺少精选联盟补采接口");
        assertTrue(foundCollectionService, "缺少 collectionService 状态接口");
    }
}
