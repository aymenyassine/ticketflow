package com.ticketflow.paymentservice.exceptions;

import feign.FeignException;
import feign.RetryableException;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import java.util.concurrent.TimeoutException;
import org.springframework.cloud.client.circuitbreaker.NoFallbackAvailableException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

@RestControllerAdvice
public class ApiExceptionHandler extends ResponseEntityExceptionHandler {

    @ExceptionHandler(WebhookAuthenticationException.class)
    ProblemDetail unauthorized(WebhookAuthenticationException ex) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.UNAUTHORIZED, ex.getMessage());
    }

    @ExceptionHandler(ResourceNotFoundException.class)
    ProblemDetail notFound(ResourceNotFoundException ex) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, ex.getMessage());
    }

    @ExceptionHandler({BusinessRuleException.class, IllegalArgumentException.class, IllegalStateException.class})
    ProblemDetail conflict(RuntimeException ex) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, ex.getMessage());
    }

    @ExceptionHandler({ObjectOptimisticLockingFailureException.class, DataIntegrityViolationException.class})
    ProblemDetail concurrentModification(RuntimeException ex) {
        return ProblemDetail.forStatusAndDetail(
                HttpStatus.CONFLICT,
                "Payment state changed concurrently. Please retry.");
    }

    @ExceptionHandler({RetryableException.class, CallNotPermittedException.class})
    ProblemDetail unavailable(RuntimeException ex) {
        return ProblemDetail.forStatusAndDetail(
                HttpStatus.SERVICE_UNAVAILABLE,
                "Booking or Customer service is unavailable");
    }

    @ExceptionHandler(FeignException.class)
    ProblemDetail remoteService(FeignException ex) {
        HttpStatus status = HttpStatus.resolve(ex.status());
        if (status == null || status.is5xxServerError()) {
            status = HttpStatus.SERVICE_UNAVAILABLE;
        }
        return ProblemDetail.forStatusAndDetail(status, "Booking or Customer service request failed");
    }

    @ExceptionHandler(NoFallbackAvailableException.class)
    ProblemDetail circuitBreakerFailure(NoFallbackAvailableException ex) {
        Throwable cause = ex.getCause();
        if (cause instanceof FeignException.NotFound) {
            return ProblemDetail.forStatus(HttpStatus.NOT_FOUND);
        }
        if (cause instanceof FeignException.BadRequest) {
            return ProblemDetail.forStatus(HttpStatus.BAD_REQUEST);
        }
        if (cause instanceof RetryableException
                || cause instanceof CallNotPermittedException
                || cause instanceof TimeoutException) {
            return unavailable(ex);
        }
        if (cause instanceof FeignException feignException) {
            return remoteService(feignException);
        }
        return unavailable(ex);
    }
}
