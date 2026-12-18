// Codex 辅助实现。MVC 和安全过滤器使用相同的最小错误结构。
package org.openhis.common.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.ResponseEntity;
import org.springframework.web.ErrorResponse;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import java.io.IOException;

@RestControllerAdvice
class ApiErrors {
    record Failure(String code, String message) {}

    static void write(HttpServletResponse response, ObjectMapper json,
                      int status, String code, String message) throws IOException {
        response.setStatus(status);
        response.setContentType("application/json;charset=UTF-8");
        response.setHeader("Cache-Control", "no-store");
        json.writeValue(response.getOutputStream(), new Failure(code, message));
    }

    @ExceptionHandler(ApiProblem.class)
    ResponseEntity<Failure> business(ApiProblem error) {
        return ResponseEntity.status(error.status()).body(new Failure(error.code(), error.getMessage()));
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class})
    ResponseEntity<Failure> badInput() {
        return ResponseEntity.badRequest().body(new Failure("BAD_INPUT", "请求格式或参数无效"));
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<Failure> failure(Exception error) {
        if (error instanceof ErrorResponse http && http.getStatusCode().is4xxClientError()) {
            return ResponseEntity.status(http.getStatusCode()).body(new Failure("INVALID_REQUEST", "请求无效"));
        }
        return ResponseEntity.internalServerError().body(new Failure("SERVICE_ERROR", "服务暂时不可用"));
    }
}
