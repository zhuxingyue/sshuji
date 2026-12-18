package com.company.sdp.common;

import lombok.Getter;

/**
 * 错误码沿用 PRD 6.4：40001/40101/40301/40401/40901/42901/50001/50301。
 */
@Getter
public enum ErrorCode {

    OK(0, "success"),
    BAD_REQUEST(40001, "参数校验失败"),
    UNAUTHORIZED(40101, "未认证或凭证已失效"),
    FORBIDDEN(40301, "无权限或未通过审批门禁"),
    NOT_FOUND(40401, "资源不存在"),
    ILLEGAL_STATE(40901, "非法状态流转或请求重复"),
    RATE_LIMITED(42901, "超出频率限制"),
    SERVER_ERROR(50001, "服务内部错误"),
    UNAVAILABLE(50301, "依赖服务不可用");

    private final int code;
    private final String message;

    ErrorCode(int code, String message) {
        this.code = code;
        this.message = message;
    }
}
