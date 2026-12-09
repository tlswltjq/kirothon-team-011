package dev.kirothon.resume.web;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.http.ResponseEntity;

class GlobalExceptionHandlerTest {
    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();

    @Test
    void lockWaitTimeoutIs503WithRetryAfterAndNoDetails() {
        for (Exception e : new Exception[] {new CannotAcquireLockException("Timeout trying to lock table RESUME"),
            new QueryTimeoutException("secret sql text")}) {
            ResponseEntity<ApiError> res = handler.busy(e);
            assertThat(res.getStatusCode().value()).isEqualTo(503);
            assertThat(res.getHeaders().getFirst("Retry-After")).isEqualTo("2");
            assertThat(res.getBody().code()).isEqualTo("BUSY");
            assertThat(res.getBody().message()).doesNotContain("RESUME").doesNotContain("sql");
        }
    }
}
