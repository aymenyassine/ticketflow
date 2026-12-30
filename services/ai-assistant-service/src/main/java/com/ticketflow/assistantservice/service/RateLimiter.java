package com.ticketflow.assistantservice.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Limite les appels au modèle par utilisateur, sur une fenêtre fixe d'une minute. */
@Component
public class RateLimiter {

    private static final Duration WINDOW = Duration.ofMinutes(1);

    private final Clock clock;
    private final int requestsPerMinute;
    private final Map<String, Window> windows = new ConcurrentHashMap<>();

    public RateLimiter(Clock clock,
            @Value("${ticketflow.assistant.requests-per-minute:10}") int requestsPerMinute) {
        this.clock = clock;
        this.requestsPerMinute = requestsPerMinute;
    }

    public boolean tryAcquire(String subject) {
        Instant now = clock.instant();
        Window window = windows.compute(subject, (key, current) -> current == null || current.isOver(now)
                ? new Window(now, 1)
                : new Window(current.startedAt(), current.count() + 1));
        return window.count() <= requestsPerMinute;
    }

    @Scheduled(fixedDelay = 300_000L)
    void removeFinishedWindows() {
        Instant now = clock.instant();
        windows.values().removeIf(window -> window.isOver(now));
    }

    private record Window(Instant startedAt, int count) {
        boolean isOver(Instant now) {
            return !now.isBefore(startedAt.plus(WINDOW));
        }
    }
}
