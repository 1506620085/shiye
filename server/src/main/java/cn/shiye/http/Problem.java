package cn.shiye.http;

import org.springframework.http.HttpStatus;

public class Problem extends RuntimeException {
    final HttpStatus status;
    final String code;

    public Problem(HttpStatus status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    public static Problem invalid(String message) {
        return new Problem(HttpStatus.BAD_REQUEST, "INVALID_INPUT", message);
    }

    public boolean retryable() {
        return status.is5xxServerError() || status==HttpStatus.TOO_MANY_REQUESTS;
    }

    public static Problem missing(String message) {
        return new Problem(HttpStatus.NOT_FOUND, "NOT_FOUND", message);
    }

    public static Problem conflict(String message) {
        return new Problem(HttpStatus.CONFLICT, "CONFLICT", message);
    }
}
