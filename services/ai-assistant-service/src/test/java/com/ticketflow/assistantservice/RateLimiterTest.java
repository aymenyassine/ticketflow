package com.ticketflow.assistantservice;

import com.ticketflow.assistantservice.service.RateLimiter;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class RateLimiterTest {

    @Test
    void limitsEachUserSeparatelyAndResetsAfterOneMinute() {
        Instant start = Instant.parse("2027-01-10T10:00:00Z");
        Clock clock = mock(Clock.class);
        when(clock.instant()).thenReturn(start);
        RateLimiter limiter = new RateLimiter(clock, 2);

        assertThat(limiter.tryAcquire("alice")).isTrue();
        assertThat(limiter.tryAcquire("alice")).isTrue();
        assertThat(limiter.tryAcquire("alice")).isFalse();
        assertThat(limiter.tryAcquire("bob")).isTrue();

        when(clock.instant()).thenReturn(start.plusSeconds(59));
        assertThat(limiter.tryAcquire("alice")).isFalse();
        when(clock.instant()).thenReturn(start.plusSeconds(60));
        assertThat(limiter.tryAcquire("alice")).isTrue();
    }
}
