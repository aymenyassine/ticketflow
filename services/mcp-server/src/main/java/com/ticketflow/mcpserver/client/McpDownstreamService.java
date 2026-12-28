package com.ticketflow.mcpserver.client;

import com.ticketflow.mcpserver.client.view.BookingStatusView;
import com.ticketflow.mcpserver.client.view.PublicEventDetailView;
import com.ticketflow.mcpserver.client.view.PublicEventPageView;
import com.ticketflow.mcpserver.exception.McpDownstreamUnavailableException;
import com.ticketflow.mcpserver.exception.McpForbiddenException;
import com.ticketflow.mcpserver.exception.McpResourceNotFoundException;
import com.ticketflow.mcpserver.exception.McpToolValidationException;
import com.ticketflow.mcpserver.exception.McpUnauthorizedException;
import feign.FeignException;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

/**
 * Executes downstream OpenFeign calls to event-service and booking-service
 * behind Resilience4j circuit breakers, translating downstream errors into
 * controlled MCP exceptions without ever returning false success.
 */
@Service
public class McpDownstreamService {

    private final McpEventFeignClient eventClient;
    private final McpBookingFeignClient bookingClient;
    private final CircuitBreaker eventCircuitBreaker;
    private final CircuitBreaker bookingCircuitBreaker;

    public McpDownstreamService(
            McpEventFeignClient eventClient,
            McpBookingFeignClient bookingClient,
            ObjectProvider<CircuitBreakerRegistry> circuitBreakerRegistryProvider) {
        this.eventClient = eventClient;
        this.bookingClient = bookingClient;
        CircuitBreakerRegistry registry = circuitBreakerRegistryProvider
                .getIfAvailable(CircuitBreakerRegistry::ofDefaults);
        this.eventCircuitBreaker = registry.circuitBreaker("event-service");
        this.bookingCircuitBreaker = registry.circuitBreaker("booking-service");
    }

    public PublicEventPageView searchPublicEvents(Map<String, Object> validatedArgs) {
        Map<String, String> queryParams = new LinkedHashMap<>();
        validatedArgs.forEach((key, value) -> {
            if (value != null) {
                queryParams.put(key, value.toString());
            }
        });
        return execute("event-service", eventCircuitBreaker, () -> eventClient.search(queryParams));
    }

    public PublicEventDetailView getPublicEvent(UUID eventId) {
        return execute("event-service", eventCircuitBreaker, () -> eventClient.get(eventId));
    }

    public List<BookingStatusView> getMyBookings(String bearerToken, String statusFilter, int limit) {
        List<BookingStatusView> bookings = execute(
                "booking-service",
                bookingCircuitBreaker,
                () -> bookingClient.getMine(bearerToken));
        if (bookings == null) {
            return List.of();
        }
        return bookings.stream()
                .filter(b -> statusFilter == null || statusFilter.equalsIgnoreCase(b.status()))
                .limit(limit)
                .toList();
    }

    public BookingStatusView getBookingStatus(UUID bookingId, String bearerToken) {
        return execute(
                "booking-service",
                bookingCircuitBreaker,
                () -> bookingClient.get(bookingId, bearerToken));
    }

    private <T> T execute(String serviceName, CircuitBreaker circuitBreaker, Supplier<T> supplier) {
        try {
            return circuitBreaker.executeSupplier(supplier);
        } catch (Throwable ex) {
            throw translateException(serviceName, ex);
        }
    }

    private RuntimeException translateException(String serviceName, Throwable ex) {
        Throwable current = ex;
        for (int depth = 0; current != null && depth < 5; depth++) {
            if (current instanceof CallNotPermittedException cnp) {
                return new McpDownstreamUnavailableException(
                        "Downstream service '" + serviceName + "' is temporarily unavailable (circuit open)", cnp);
            }
            if (current instanceof FeignException.NotFound) {
                return new McpResourceNotFoundException("Requested resource was not found");
            }
            if (current instanceof FeignException.Forbidden) {
                return new McpForbiddenException("Access denied by " + serviceName);
            }
            if (current instanceof FeignException.Unauthorized) {
                return new McpUnauthorizedException("Delegated credentials rejected by " + serviceName);
            }
            if (current instanceof FeignException.BadRequest) {
                return new McpToolValidationException("Downstream validation failed for " + serviceName);
            }
            if (current instanceof FeignException feignEx) {
                return new McpDownstreamUnavailableException(
                        "Downstream service '" + serviceName + "' failed with status " + feignEx.status(), feignEx);
            }
            current = current.getCause();
        }
        return new McpDownstreamUnavailableException(
                "Downstream service '" + serviceName + "' is unavailable", ex);
    }
}
