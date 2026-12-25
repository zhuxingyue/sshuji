package com.company.sdp.module.m4script.dto;

import lombok.Data;

import java.util.List;
import java.util.Map;

/**
 * 脚本工作台请求体（M4.1）。
 */
public final class ScriptDtos {

    private ScriptDtos() {
    }

    /** 新建/更新脚本（更新为补丁语义：字段为 null 表示保持原值）。 */
    @Data
    public static class ScriptRequest {
        private String name;
        private String demandId;
        /** python / javascript */
        private String language;
        private String description;
        private String content;
        private List<String> dependencyManifest;
        private List<String> networkWhitelist;
        private Map<String, Object> params;
        private Integer timeoutMs;
        /** manual / ai_generated / imported */
        private String sourceType;
        private String changeNote;
    }

    /** 未保存草稿的内联检查。 */
    @Data
    public static class CheckRequest {
        /** python / node / javascript */
        private String runtime;
        /** python / javascript（未传 runtime 时按语言映射运行时） */
        private String language;
        private String content;
        private List<String> dependencyManifest;
        private List<String> networkWhitelist;
    }

    /** 试运行（沙箱 dry_run）。 */
    @Data
    public static class DryRunRequest {
        private Map<String, Object> params;
        private List<Map<String, Object>> inputRows;
    }

    @Data
    public static class SubmitRequest {
        private String opinion;
    }

    @Data
    public static class RestoreRequest {
        private String changeNote;
    }
}
