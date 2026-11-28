package com.geg.gastrodia.controller;

import com.geg.gastrodia.dto.ApiResponse;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * 统一异常处理：异常时不给看似确定的错误结论，统一转成友好提示，界面不出现堆栈。
 */
/* 仅拦截本项目 Controller 的异常；避免静态资源（/uploads/**）出错时，
   把 ApiResponse(JSON) 写回 image/* 响应而触发二次转换异常。 */
@RestControllerAdvice(basePackages = "com.geg.gastrodia.controller")
public class GlobalExceptionHandler {

    @ExceptionHandler(Exception.class)
    public ApiResponse<Object> handle(Exception e) {
        // 不向前端暴露堆栈，仅返回可操作提示
        return ApiResponse.fail("处理失败，请人工核对后重试（" + safeMessage(e) + "）");
    }

    private String safeMessage(Exception e) {
        String m = e.getMessage();
        if (m == null || m.isBlank()) return "未知错误";
        return m.length() > 80 ? m.substring(0, 80) : m;
    }
}
