package com.company.sdp.module.result.infrastructure;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.List;

/**
 * 用户结果列表字段显示偏好（业务库 user_result_column_pref）。
 * 偏好属于平台配置数据，不放结果库，避免与结果数据混用。
 */
@Repository
public class ResultColumnPrefRepository {

    private final JdbcTemplate jdbc;

    public ResultColumnPrefRepository(@Qualifier("bizJdbcTemplate") JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** 未保存过返回 null。 */
    public String find(String userId, String demandId, String tableKey) {
        List<String> list = jdbc.queryForList(
                "SELECT columns_json FROM user_result_column_pref WHERE user_id=? AND demand_id=? AND table_key=?",
                String.class, userId, demandId, tableKey);
        return list.isEmpty() ? null : list.get(0);
    }

    /** 幂等写入：同一 用户+需求+子表 只保留一条，重复保存覆盖上次选择。 */
    public void upsert(String prefId, String userId, String demandId, String tableKey, String columnsJson) {
        jdbc.update("INSERT INTO user_result_column_pref(pref_id,user_id,demand_id,table_key,columns_json) "
                        + "VALUES(?,?,?,?,?) ON DUPLICATE KEY UPDATE columns_json=VALUES(columns_json), "
                        + "update_time=CURRENT_TIMESTAMP(3)",
                prefId, userId, demandId, tableKey, columnsJson);
    }
}
