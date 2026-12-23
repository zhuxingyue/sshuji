package com.company.sdp.module.result.infrastructure;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ResultRepositoryInsertTest {

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void insertResultsChunksBatchUpdateBy500() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        NamedParameterJdbcTemplate named = mock(NamedParameterJdbcTemplate.class);
        ResultRepository repository = new ResultRepository(jdbc, named);
        when(jdbc.batchUpdate(anyString(), anyList())).thenReturn(new int[0]);

        List<Map<String, Object>> rows = new ArrayList<>();
        for (int i = 0; i < 1200; i++) {
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("job_id", "J1");
            r.put("batch_no", "B1");
            r.put("trace_id", "T1");
            r.put("watermark", String.valueOf(i));
            r.put("collect_time", LocalDateTime.now());
            r.put("data_md5", "md5-" + i);
            r.put("row_status", "正常");
            r.put("c_title", "v" + i);
            rows.add(r);
        }

        repository.insertResults("r_test", List.of("c_title"), rows);

        // 1200 行拆分为 500 + 500 + 200 三次批量写入
        org.mockito.ArgumentCaptor<String> sqlCaptor = org.mockito.ArgumentCaptor.forClass(String.class);
        org.mockito.ArgumentCaptor<List> argsCaptor = org.mockito.ArgumentCaptor.forClass(List.class);
        verify(jdbc, times(3)).batchUpdate(sqlCaptor.capture(), argsCaptor.capture());
        assertEquals("INSERT INTO `r_test`(job_id,batch_no,trace_id,watermark,collect_time,data_md5,row_status,`c_title`) "
                + "VALUES(?,?,?,?,?,?,?,?)", sqlCaptor.getValue());
        List<List> chunks = argsCaptor.getAllValues();
        assertEquals(500, chunks.get(0).size());
        assertEquals(500, chunks.get(1).size());
        assertEquals(200, chunks.get(2).size());
        assertEquals(8, ((Object[]) chunks.get(2).get(199)).length);
        assertEquals("v1199", ((Object[]) chunks.get(2).get(199))[7]);
    }
}
