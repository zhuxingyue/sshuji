package com.company.sdp.common;

import lombok.Getter;

@Getter
public class BizException extends RuntimeException {

    private final int code;

    public BizException(ErrorCode errorCode) {
        super(errorCode.getMessage());
        this.code = errorCode.getCode();
    }

    public BizException(ErrorCode errorCode, String message) {
        super(message);
        this.code = errorCode.getCode();
    }

    public BizException(int code, String message) {
        super(message);
        this.code = code;
    }

    public static BizException badRequest(String msg) {
        return new BizException(ErrorCode.BAD_REQUEST, msg);
    }

    public static BizException forbidden(String msg) {
        return new BizException(ErrorCode.FORBIDDEN, msg);
    }

    public static BizException notFound(String msg) {
        return new BizException(ErrorCode.NOT_FOUND, msg);
    }

    public static BizException conflict(String msg) {
        return new BizException(ErrorCode.ILLEGAL_STATE, msg);
    }
}
