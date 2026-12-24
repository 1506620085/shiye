package cn.shiye.http;

import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.ErrorResponse;
import org.springframework.web.util.DisconnectedClientHelper;
import software.amazon.awssdk.core.exception.SdkException;

@RestControllerAdvice
public class ApiErrors {
    private static final Logger log = LoggerFactory.getLogger(ApiErrors.class);
    record Body(String code, String message, String requestId) {}

    @ExceptionHandler(Exception.class)
    ResponseEntity<Body> handle(Exception ex, HttpServletResponse res) {
        String requestId = res.getHeader("X-Request-Id");
        if (res.isCommitted()) {
            if (DisconnectedClientHelper.isClientDisconnectedException(ex)) {
                log.debug("client disconnected request={}",requestId);
                return null;
            }
            log.warn("stream failed request={} cause={}", requestId, ex.getClass().getSimpleName());
            return null;
        }
        Problem p;
        if (ex instanceof Problem problem) {
            p = problem;
        } else if (ex instanceof HttpMessageNotReadableException) {
            p = Problem.invalid("请检查请求内容、日期和金额格式");
        } else if (ex instanceof DataIntegrityViolationException) {
            p = Problem.conflict("名称重复或资料仍被引用，请刷新后再试");
        } else if (ex instanceof DataAccessException || ex instanceof CannotCreateTransactionException) {
            p = new Problem(HttpStatus.SERVICE_UNAVAILABLE, "DATABASE_ERROR", "数据库操作失败，请稍后重试");
        } else if (ex instanceof SdkException) {
            p = new Problem(HttpStatus.SERVICE_UNAVAILABLE, "STORAGE_ERROR", "RustFS 操作失败，请稍后重试");
        } else if (ex instanceof ErrorResponse error) {
            p = new Problem(HttpStatus.valueOf(error.getStatusCode().value()), "REQUEST_ERROR", "请求地址或参数不正确");
        } else {
            p = new Problem(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR", "服务暂时无法完成操作");
        }
        if (p.status.is5xxServerError()) {
            log.error("request={} code={} cause={}", requestId, p.code, ex.getClass().getSimpleName());
        }
        return ResponseEntity.status(p.status).body(new Body(p.code, p.getMessage(), requestId));
    }
}
