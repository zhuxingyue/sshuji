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
        /**
         * 绑定凭证（sandbox-credential-vault）：null=保持不变；空串=解除绑定；
         * 非空=绑定并写入 params.credential_ref（仅保存凭证ID，不含明文）。
         */
        private String credentialRef;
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
        /** 本次试运行使用的凭证：null=按脚本绑定（params.credential_ref）；空串=不注入；非空=临时指定。 */
        private String credentialRef;
    }

    @Data
    public static class SubmitRequest {
        private String opinion;
    }

    @Data
    public static class RestoreRequest {
        private String changeNote;
    }

    /** AI 改稿（仅返回 diff 建议，不落库、不自动保存/执行）。 */
    @Data
    public static class AiRewriteRequest {
        /** 自然语言局部改稿指令 */
        private String instruction;
        /** 待改稿内容；未传时取脚本已保存内容 */
        private String content;
        /** 可选；未传时取脚本语言 */
        private String language;
    }
}
