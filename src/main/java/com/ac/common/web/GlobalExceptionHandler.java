package com.ac.common.web;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.BindException;
import org.springframework.validation.FieldError;
import org.springframework.validation.ObjectError;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.servlet.NoHandlerFoundException;

import javax.validation.ConstraintViolation;
import javax.validation.ConstraintViolationException;
import java.util.Iterator;
import java.util.List;

/**
 * 全局异常处理：业务异常按 code 返回，未捕获异常统一 50000 且 msg 不含堆栈。
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(BizException.class)
    public Result<Void> handleBizException(BizException e) {
        log.warn("[biz] code={} msg={}", e.getCode(), e.getMessage());
        return Result.fail(e.getCode(), e.getMessage());
    }

    @ExceptionHandler(BindException.class)
    public Result<Void> handleBindException(BindException e) {
        String detail = firstBindMessage(e);
        log.warn("[param] bind invalid: {}", detail);
        return Result.fail(ResultCode.PARAM_INVALID.getCode(), "参数校验失败：" + detail);
    }

    @ExceptionHandler(ConstraintViolationException.class)
    public Result<Void> handleConstraintViolation(ConstraintViolationException e) {
        String detail = "参数不合法";
        if (e.getConstraintViolations() != null && !e.getConstraintViolations().isEmpty()) {
            Iterator<ConstraintViolation<?>> it = e.getConstraintViolations().iterator();
            ConstraintViolation<?> violation = it.next();
            detail = violation.getPropertyPath() + " " + violation.getMessage();
        }
        log.warn("[param] constraint invalid: {}", detail);
        return Result.fail(ResultCode.PARAM_INVALID.getCode(), "参数校验失败：" + detail);
    }

    @ExceptionHandler(MissingServletRequestParameterException.class)
    public Result<Void> handleMissingParam(MissingServletRequestParameterException e) {
        log.warn("[param] missing: {}", e.getParameterName());
        return Result.fail(ResultCode.PARAM_INVALID.getCode(), "参数校验失败：缺少参数 " + e.getParameterName());
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public Result<Void> handleTypeMismatch(MethodArgumentTypeMismatchException e) {
        log.warn("[param] type mismatch: {}", e.getName());
        return Result.fail(ResultCode.PARAM_INVALID.getCode(), "参数校验失败：参数 " + e.getName() + " 格式错误");
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public Result<Void> handleNotReadable(HttpMessageNotReadableException e) {
        log.warn("[param] body unreadable: {}", e.getMessage());
        return Result.fail(ResultCode.PARAM_INVALID.getCode(), "参数校验失败：请求体不是合法 JSON");
    }

    @ExceptionHandler(NoHandlerFoundException.class)
    public Result<Void> handleNoHandler(NoHandlerFoundException e) {
        log.warn("[404] no handler: {} {}", e.getHttpMethod(), e.getRequestURL());
        return Result.fail(ResultCode.NOT_FOUND.getCode(), "资源不存在");
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public Result<Void> handleMethodNotSupported(HttpRequestMethodNotSupportedException e) {
        log.warn("[405] method not supported: {}", e.getMessage());
        return Result.fail(ResultCode.PARAM_INVALID.getCode(), "参数校验失败：请求方法不支持");
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public Result<Void> handleMaxUploadSize(MaxUploadSizeExceededException e) {
        // 容器层（Tomcat multipart）先于业务校验拦截超大文件时，也统一返回 40001 而不是 50000
        log.warn("[param] upload too large: {}", e.getMessage());
        return Result.fail(ResultCode.PARAM_INVALID.getCode(), "参数校验失败：文件大小超过上限（单文件最大 20MB）");
    }

    @ExceptionHandler(Exception.class)
    public Result<Void> handleException(Exception e) {
        // 服务端记录完整堆栈，对外只返回固定文案，绝不把堆栈写进 msg
        log.error("[500] 未捕获异常", e);
        return Result.fail(ResultCode.INTERNAL_ERROR.getCode(), ResultCode.INTERNAL_ERROR.getMsg());
    }

    private String firstBindMessage(BindException e) {
        List<FieldError> fieldErrors = e.getBindingResult().getFieldErrors();
        if (fieldErrors != null && !fieldErrors.isEmpty()) {
            FieldError fieldError = fieldErrors.get(0);
            String defaultMessage = fieldError.getDefaultMessage();
            return fieldError.getField() + " " + (defaultMessage == null ? "不合法" : defaultMessage);
        }
        List<ObjectError> globalErrors = e.getBindingResult().getGlobalErrors();
        if (globalErrors != null && !globalErrors.isEmpty()) {
            String defaultMessage = globalErrors.get(0).getDefaultMessage();
            return defaultMessage == null ? "参数不合法" : defaultMessage;
        }
        return "参数不合法";
    }
}
