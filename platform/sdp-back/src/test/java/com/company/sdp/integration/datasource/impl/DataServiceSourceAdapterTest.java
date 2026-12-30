package com.company.sdp.integration.datasource.impl;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DataServiceSourceAdapterTest {

    @Test
    void isAlreadyRunningMessageMatchesRunningHints() {
        assertTrue(DataServiceSourceAdapter.isAlreadyRunningMessage("采集任务进行中，请勿重复提交"));
        assertTrue(DataServiceSourceAdapter.isAlreadyRunningMessage("任务已在运行，请稍后"));
        assertTrue(DataServiceSourceAdapter.isAlreadyRunningMessage("Task is Already Running"));
        assertTrue(DataServiceSourceAdapter.isAlreadyRunningMessage("请勿重复提交"));
        assertFalse(DataServiceSourceAdapter.isAlreadyRunningMessage("任务锁服务异常，请稍后重试"));
        assertFalse(DataServiceSourceAdapter.isAlreadyRunningMessage("参数不合法"));
        assertFalse(DataServiceSourceAdapter.isAlreadyRunningMessage(null));
        assertFalse(DataServiceSourceAdapter.isAlreadyRunningMessage(" "));
    }
}
