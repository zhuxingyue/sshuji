package com.company.sdp.module.m2source.application;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * 数据服务（SERVICE）对接的采集执行服务接口目录。
 * 目录数据来自数据库配置（collection_service / collection_service_action，由「数据服务管理」页面维护），
 * 通过 ServiceController GET /api/v1/sources/service-catalog 暴露给前端数据源表单。
 */
@Component
@RequiredArgsConstructor
public class CollectionServiceCatalog {

    private final CollectionServiceCatalogService catalogService;

    public Map<String, Object> catalog() {
        return catalogService.catalog();
    }
}
