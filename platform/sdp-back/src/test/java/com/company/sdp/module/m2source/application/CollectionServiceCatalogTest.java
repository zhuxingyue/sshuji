package com.company.sdp.module.m2source.application;

import com.company.sdp.common.BizException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class CollectionServiceCatalogTest {

    @Test
    void normalizeMethodSupportsRestMethodsAndRejectsUnknown() {
        assertEquals("GET", CollectionServiceCatalogService.normalizeMethod(null));
        assertEquals("GET", CollectionServiceCatalogService.normalizeMethod(" "));
        assertEquals("POST", CollectionServiceCatalogService.normalizeMethod("post"));
        assertEquals("PUT", CollectionServiceCatalogService.normalizeMethod(" Put "));
        assertEquals("PATCH", CollectionServiceCatalogService.normalizeMethod("patch"));
        assertEquals("DELETE", CollectionServiceCatalogService.normalizeMethod("delete"));
        assertThrows(BizException.class, () -> CollectionServiceCatalogService.normalizeMethod("HEAD"));
    }

    @Test
    void normalizeParamLocationSupportsQueryAndBodyOnly() {
        assertEquals("QUERY", CollectionServiceCatalogService.normalizeParamLocation(null));
        assertEquals("QUERY", CollectionServiceCatalogService.normalizeParamLocation("query"));
        assertEquals("BODY", CollectionServiceCatalogService.normalizeParamLocation(" body "));
        assertThrows(BizException.class, () -> CollectionServiceCatalogService.normalizeParamLocation("PATH"));
    }
}
