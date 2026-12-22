package com.ticketflow.notificationservice.exceptions;

import feign.FeignException;
import feign.RetryableException;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import java.util.concurrent.TimeoutException;
import org.springframework.cloud.client.circuitbreaker.NoFallbackAvailableException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

@RestControllerAdvice
public class ApiExceptionHandler extends ResponseEntityExceptionHandler {

    @ExceptionHandler({RetryableException.class, CallNotPermittedException.class, TimeoutException.class})
    ProblemDetail unavailable(Exception ex) {
        return ProblemDetail.forStatusAndDetail(
                HttpStatus.SERVICE_UNAVAILABLE,
                "Customer service is unavailable");
    }

    @ExceptionHandler(FeignException.class)
    ProblemDetail remoteService(FeignException ex) {
        HttpStatus status = HttpStatus.resolve(ex.status());
        if (status == null || status.is5xxServerError()) {
            status = HttpStatus.SERVICE_UNAVAILABLE;
        }
        return ProblemDetail.forStatusAndDetail(status, "Customer service request failed");
    }

    @ExceptionHandler(NoFallbackAvailableException.class)
    ProblemDetail circuitBreakerFailure(NoFallbackAvailableException ex) {
        Throwable cause = ex.getCause();
        if (cause instanceof FeignException.NotFound) {
            return ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, "Customer not found");
        }
        if (cause instanceof FeignException.BadRequest) {
            return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "Invalid customer request");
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
