package com.example.booking_service;

import com.example.booking_service.client.EventInventoryFeignClient;
import com.example.booking_service.client.dto.InventoryCommitRequest;
import com.example.booking_service.client.dto.InventoryHoldRequest;
import com.example.booking_service.client.dto.InventoryHoldView;
import feign.FeignException;
import feign.Request;
import feign.Response;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeoutException;
import org.springframework.cloud.client.circuitbreaker.NoFallbackAvailableException;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** In-memory Event inventory following InventoryService: same keys, states and conflicts. */
class FakeEventInventory implements EventInventoryFeignClient {
    enum State { HOLD, COMMITTED, RELEASED, REVERSED }

    static final class Hold {
        final UUID id = UUID.randomUUID();
        final InventoryHoldRequest request;
        final String key;
        State state = State.HOLD;
        UUID paymentId;
        Instant expiresAt = Instant.now().plusSeconds(900);

        Hold(InventoryHoldRequest request, String key) {
            this.request = request;
            this.key = key;
        }
    }

    private final Map<String, Hold> holds = new LinkedHashMap<>();
    final List<String> calls = new ArrayList<>();
    int capacity = 100;
    String title = "Concert";
    boolean down;
    boolean holdAnswersTooLate;
    /** Status answered although the hold was created, or 0. */
    int holdFailsAfterCreating;
    boolean releaseConflicts;
    /** Zero-based index of the commit call that times out before reaching Event. */
    int failingCommit = -1;
    int commits;
    boolean calledInsideTransaction;
    Runnable beforeHold = () -> { };
    Runnable afterHold = () -> { };

    @Override public InventoryHoldView hold(UUID eventId, String authorization, String key, InventoryHoldRequest request) {
        beforeHold.run();
        InventoryHoldView view = doHold(eventId, key, request);
        afterHold.run();
        return view;
    }

    private synchronized InventoryHoldView doHold(UUID eventId, String key, InventoryHoldRequest request) {
        called("hold");
        Hold hold = holds.get(key);
        if (hold == null) {
            if (request.quantity() > available()) throw status(409);
            hold = new Hold(request, key);
            holds.put(key, hold);
        } else if (!hold.request.equals(request)) {
            throw status(409);
        }
        if (holdAnswersTooLate) throw timeout();
        if (holdFailsAfterCreating != 0) throw status(holdFailsAfterCreating);
        return new InventoryHoldView(hold.id, eventId, request.tierId(), title, request.quantity(),
                BigDecimal.TEN, BigDecimal.TEN, "MAD", hold.expiresAt);
    }

    @Override public synchronized void release(UUID eventId, UUID holdId, String authorization) {
        called("release");
        if (releaseConflicts) throw status(409);
        Hold hold = find(holdId);
        if (hold.state == State.COMMITTED || hold.state == State.REVERSED) throw status(409);
        hold.state = State.RELEASED;
    }

    @Override public synchronized void commit(UUID eventId, UUID holdId, String authorization, String key,
            InventoryCommitRequest request) {
        called("commit");
        if (commits++ == failingCommit) throw timeout();
        Hold hold = find(holdId);
        if (hold.state == State.HOLD && hold.expiresAt.isAfter(Instant.now())) {
            hold.state = State.COMMITTED;
            hold.paymentId = request.paymentId();
        } else if ((hold.state != State.COMMITTED && hold.state != State.REVERSED) || !request.paymentId().equals(hold.paymentId)) {
            throw status(409);
        }
    }

    @Override public synchronized void reverseCommit(UUID eventId, UUID holdId, String authorization,
            InventoryCommitRequest request) {
        called("reverse-commit");
        Hold hold = find(holdId);
        if ((hold.state != State.COMMITTED && hold.state != State.REVERSED)
                || !request.paymentId().equals(hold.paymentId)) throw status(409);
        hold.state = State.REVERSED;
    }

    synchronized int available() {
        return capacity - holds.values().stream()
                .filter(h -> h.state == State.COMMITTED
                        || h.state == State.HOLD && h.expiresAt.isAfter(Instant.now()))
                .mapToInt(h -> h.request.quantity()).sum();
    }

    synchronized List<Hold> all() { return List.copyOf(holds.values()); }
    synchronized long count(String call) { return calls.stream().filter(call::equals).count(); }
    synchronized void expireAll() { holds.values().forEach(h -> h.expiresAt = Instant.now().minusSeconds(120)); }

    private void called(String name) {
        calls.add(name);
        calledInsideTransaction |= TransactionSynchronizationManager.isActualTransactionActive();
        if (down) throw timeout();
    }

    private Hold find(UUID id) {
        return holds.values().stream().filter(h -> h.id.equals(id)).findFirst().orElseThrow(() -> status(404));
    }

    /** Same shape as in production, where the circuit breaker wraps every failure. */
    static RuntimeException timeout() {
        return new NoFallbackAvailableException("No fallback available.", new TimeoutException("late"));
    }

    static RuntimeException status(int status) {
        Request request = Request.create(Request.HttpMethod.POST, "http://event/internal", Map.of(), null, null, null);
        return new NoFallbackAvailableException("No fallback available.", FeignException.errorStatus("inventory",
                Response.builder().status(status).request(request).headers(Map.of()).build()));
    }
}
