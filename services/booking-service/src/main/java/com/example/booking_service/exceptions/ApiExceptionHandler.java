package com.example.booking_service.exceptions;

import feign.FeignException;
import feign.RetryableException;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.cloud.client.circuitbreaker.NoFallbackAvailableException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.transaction.TransactionException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

@RestControllerAdvice
public class ApiExceptionHandler extends ResponseEntityExceptionHandler {
    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

    @ExceptionHandler(ResourceNotFoundException.class)
    ProblemDetail notFound(ResourceNotFoundException ex) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, ex.getMessage());
    }
    @ExceptionHandler({BusinessRuleException.class, IllegalArgumentException.class, IllegalStateException.class})
    ProblemDetail conflict(RuntimeException ex) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, ex.getMessage());
    }

    @ExceptionHandler({ConcurrencyFailureException.class, DataIntegrityViolationException.class})
    ProblemDetail seatsChanged(RuntimeException ex) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT,
                "Seats changed while booking. Please try again.");
    }

    @ExceptionHandler({DataAccessException.class, TransactionException.class})
    ProblemDetail databaseUnavailable(RuntimeException ex) {
        // A constraint checked at commit can arrive wrapped in a TransactionSystemException.
        for (Throwable cause = ex.getCause(); cause != null; cause = cause.getCause()) {
            if (cause instanceof DataIntegrityViolationException || cause instanceof ConcurrencyFailureException
                    || cause instanceof org.hibernate.exception.ConstraintViolationException)
                return seatsChanged(ex);
        }
        log.error("Database request failed error={} at={}", ex.getClass().getName(), origin(ex));
        return ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE,
                "Booking service is temporarily unavailable");
    }

    /** Without this, an unhandled error is forwarded to /error, which security answers with a misleading 403. */
    @ExceptionHandler(Exception.class)
    ProblemDetail unexpected(Exception ex) throws Exception {
        // Left to Spring Security, which turns them into 401 and 403.
        if (ex instanceof AccessDeniedException || ex instanceof AuthenticationException) throw ex;
        log.error("Unexpected error type={} at={}", ex.getClass().getName(), origin(ex));
        return ProblemDetail.forStatusAndDetail(HttpStatus.INTERNAL_SERVER_ERROR, "Unexpected error");
    }

    /** Where it happened in this service; the message is left out because it may quote client data. */
    private static StackTraceElement origin(Throwable ex) {
        for (StackTraceElement frame : ex.getStackTrace()) {
            if (frame.getClassName().startsWith("com.example.booking_service.") && frame.getLineNumber() > 0)
                return frame;
        }
        return ex.getStackTrace().length == 0 ? null : ex.getStackTrace()[0];
    }

    @ExceptionHandler(FeignException.class)
    ProblemDetail remoteService(FeignException ex) {
        HttpStatus status = HttpStatus.resolve(ex.status());
        if (status == null || !status.isError() || status.is5xxServerError())
            status = HttpStatus.SERVICE_UNAVAILABLE;
        log.warn("Remote service Feign error status={} type={}", ex.status(), ex.getClass().getSimpleName());
        return ProblemDetail.forStatusAndDetail(status, "Customer or Event service request failed");
    }

    @ExceptionHandler({RetryableException.class, CallNotPermittedException.class, TimeoutException.class,
            ServiceTokenUnavailableException.class})
    ProblemDetail unavailable(Exception ex) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE,
                "Customer or Event service is unavailable");
    }

    @ExceptionHandler(NoFallbackAvailableException.class)
    ProblemDetail circuitBreakerFailure(NoFallbackAvailableException ex) {
        Throwable cause = ex.getCause();
        if (cause instanceof FeignException.NotFound)
            return ProblemDetail.forStatus(HttpStatus.NOT_FOUND);
        if (cause instanceof FeignException.BadRequest)
            return ProblemDetail.forStatus(HttpStatus.BAD_REQUEST);
        if (cause instanceof RetryableException || cause instanceof CallNotPermittedException
                || cause instanceof TimeoutException)
            return unavailable(ex);
        if (cause instanceof FeignException feignException)
            return remoteService(feignException);
        return unavailable(ex);
    }
}
