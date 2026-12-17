package com.ac.common.web;

/**
 * 业务异常：由 GlobalExceptionHandler 统一转换为 Result(code, msg)。
 */
public class BizException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final int code;

    public BizException(int code, String msg) {
        super(msg);
        this.code = code;
    }

    public BizException(ResultCode resultCode) {
        super(resultCode.getMsg());
        this.code = resultCode.getCode();
    }

    public BizException(ResultCode resultCode, String msg) {
        super(msg);
        this.code = resultCode.getCode();
    }

    public int getCode() {
        return code;
    }

    public static BizException of(ResultCode resultCode) {
        return new BizException(resultCode);
    }

    public static BizException of(ResultCode resultCode, String msg) {
        return new BizException(resultCode, msg);
    }

    @Override
    public synchronized Throwable fillInStackTrace() {
        // 业务异常不需要堆栈，降低开销
        return this;
    }
}
