package com.dyx.market.auth.config;

import com.dyx.market.types.enums.ResponseCode;
import com.dyx.market.types.exception.AppException;
import com.dyx.market.trigger.api.response.Response;
import com.dyx.market.types.web.ResponseHttpStatusMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * 认证模块统一 HTTP 异常处理。
 *
 * <p>将 {@link AppException} 与系统异常映射为统一 {@link Response}，减少 Controller 内重复 try/catch。</p>
 */
@Slf4j
@RestControllerAdvice(basePackages = "com.dyx.market.auth")
public class AuthExceptionHandler {

    @ExceptionHandler({org.springframework.http.converter.HttpMessageNotReadableException.class,
            org.springframework.web.bind.MissingServletRequestParameterException.class})
    public ResponseEntity<Response<Void>> handleInvalidRequest(Exception e) {
        return ResponseEntity.badRequest().body(Response.<Void>builder()
                .code(ResponseCode.ILLEGAL_PARAMETER.getCode()).info("请求参数格式不正确").build());
    }

    @ExceptionHandler(AppException.class)
    public ResponseEntity<Response<Void>> handleAppException(AppException e) {
        log.warn("Auth business error code:{} info:{}", e.getCode(), e.getInfo());
        Response<Void> body = Response.<Void>builder().code(e.getCode()).info(e.getInfo()).build();
        return ResponseEntity.status(ResponseHttpStatusMapper.toHttpStatus(e.getCode())).body(body);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<Response<Void>> handleException(Exception e) {
        log.error("Auth system error", e);
        Response<Void> body = Response.<Void>builder()
                .code(ResponseCode.UN_ERROR.getCode())
                .info(ResponseCode.UN_ERROR.getInfo())
                .build();
        return ResponseEntity.status(ResponseHttpStatusMapper.toHttpStatus(body.getCode())).body(body);
    }
}
