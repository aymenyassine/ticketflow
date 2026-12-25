package com.example.booking_service.exceptions;

import static org.junit.jupiter.api.Assertions.*;

import com.example.booking_service.client.ServiceTokenProvider;
import feign.FeignException;
import feign.Request;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.Test;
import org.springframework.cloud.client.circuitbreaker.NoFallbackAvailableException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;

class ApiExceptionHandlerTest {
    private final ApiExceptionHandler handler = new ApiExceptionHandler();

    @Test
    void missingEventStaysNotFoundWhenFeignIsWrappedByCircuitBreaker() {
        FeignException.NotFound missing = new FeignException.NotFound(
                "Event not found", Request.create(Request.HttpMethod.GET,
                        "http://localhost/api/v1/events/missing", Map.of(), null,
                        StandardCharsets.UTF_8), null, Map.of());

        assertEquals(HttpStatus.NOT_FOUND.value(), handler.circuitBreakerFailure(
                new NoFallbackAvailableException("No fallback", missing)).getStatus());
    }

    @Test
    void eventTimeoutBecomesServiceUnavailable() {
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE.value(), handler.circuitBreakerFailure(
                new NoFallbackAvailableException("No fallback", new TimeoutException())).getStatus());
    }

    @Test
    void missingServiceTokenBecomesGenericServiceUnavailable() {
        // Blank secret: fails before any call to the identity provider.
        var tokens = new ServiceTokenProvider("http://localhost:1/token", "booking-service", "");
        var failure = assertThrows(ServiceTokenUnavailableException.class, tokens::authorizationHeader);

        ProblemDetail problem = handler.unavailable(failure);

        assertEquals(HttpStatus.SERVICE_UNAVAILABLE.value(), problem.getStatus());
        assertEquals("Customer or Event service is unavailable", problem.getDetail());
        assertFalse(failure.getMessage().contains("secret"));
    }

    @Test
    void unreachableIdentityProviderDoesNotLeakItsAddress() {
        var tokens = new ServiceTokenProvider("http://localhost:1/token", "booking-service", "unit-test-value");
        var failure = assertThrows(ServiceTokenUnavailableException.class, tokens::authorizationHeader);
        assertFalse(failure.getMessage().contains("localhost"));
        assertNull(failure.getCause());
    }
}
