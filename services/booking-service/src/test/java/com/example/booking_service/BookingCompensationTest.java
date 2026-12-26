package com.example.booking_service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.example.booking_service.client.CustomerFeignClient;
import com.example.booking_service.client.EventCatalogueFeignClient;
import com.example.booking_service.client.EventInventoryFeignClient;
import com.example.booking_service.client.ServiceTokenProvider;
import com.example.booking_service.client.dto.CustomerEligibilityView;
import com.example.booking_service.client.dto.CustomerView;
import com.example.booking_service.client.dto.EventView;
import com.example.booking_service.client.dto.InventoryCommitRequest;
import com.example.booking_service.client.dto.InventoryHoldView;
import com.example.booking_service.dto.BookingResponse;
import com.example.booking_service.dto.CreateBookingRequest;
import com.example.booking_service.entities.Booking;
import com.example.booking_service.entities.BookingStatus;
import com.example.booking_service.entities.HoldReference;
import com.example.booking_service.entities.HoldState;
import com.example.booking_service.entities.SeatInventory;
import com.example.booking_service.exceptions.BusinessRuleException;
import com.example.booking_service.exceptions.ServiceTokenUnavailableException;
import com.example.booking_service.repos.BookingRepo;
import com.example.booking_service.repos.HoldReferenceRepo;
import com.example.booking_service.repos.SeatInventoryRepo;
import com.example.booking_service.service.BookingInventoryJob;
import com.example.booking_service.service.BookingService;
import com.example.booking_service.service.InventoryCompensationService;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.cloud.client.circuitbreaker.NoFallbackAvailableException;
import org.springframework.context.annotation.Bean;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.TransactionExecution;
import org.springframework.transaction.TransactionExecutionListener;

/** TF-014: holds are attached to a saved booking or given back, whatever fails in between. */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:tf014;DB_CLOSE_DELAY=-1",
        "ticketflow.booking.distributed-inventory=true"})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@ExtendWith(OutputCaptureExtension.class)
class BookingCompensationTest {
    private static final AtomicBoolean FAIL_BEFORE_COMMIT = new AtomicBoolean();
    private static final AtomicBoolean FAIL_AFTER_COMMIT = new AtomicBoolean();
    private static final long OWNER = 7L;

    @TestConfiguration
    static class CommitFailures {
        @Bean TransactionExecutionListener commitFailures() {
            return new TransactionExecutionListener() {
                @Override public void beforeCommit(TransactionExecution transaction) {
                    if (FAIL_BEFORE_COMMIT.getAndSet(false)) throw new IllegalStateException("commit refused");
                }
                @Override public void afterCommit(TransactionExecution transaction, Throwable failure) {
                    if (FAIL_AFTER_COMMIT.getAndSet(false)) throw new IllegalStateException("acknowledgement lost");
                }
            };
        }
    }

    @Autowired MockMvc mvc;
    @Autowired BookingService service;
    @Autowired InventoryCompensationService compensation;
    @Autowired BookingRepo bookings;
    @Autowired HoldReferenceRepo references;
    @MockitoSpyBean SeatInventoryRepo seats;
    @Autowired EntityManager entityManager;
    @Autowired JdbcTemplate jdbc;
    @MockitoBean CustomerFeignClient customers;
    @MockitoBean EventCatalogueFeignClient catalogue;
    @MockitoBean EventInventoryFeignClient inventory;
    @MockitoBean ServiceTokenProvider tokens;

    private final FakeEventInventory event = new FakeEventInventory();
    private final UUID eventId = UUID.randomUUID();
    private final UUID standard = UUID.randomUUID();
    private final UUID vip = UUID.randomUUID();
    private BookingInventoryJob job;

    @BeforeEach void setUp() {
        for (String table : List.of("booking_line", "simple_bookings", "inventory_hold_reference", "seat_inventory"))
            jdbc.update("delete from " + table);
        FAIL_BEFORE_COMMIT.set(false);
        FAIL_AFTER_COMMIT.set(false);
        doAnswer(delegatesTo(event)).when(inventory).hold(any(), any(), any(), any());
        doAnswer(delegatesTo(event)).when(inventory).release(any(), any(), any());
        doAnswer(delegatesTo(event)).when(inventory).commit(any(), any(), any(), any(), any());
        doAnswer(delegatesTo(event)).when(inventory).reverseCommit(any(), any(), any(), any());
        when(tokens.authorizationHeader()).thenReturn("Bearer service-token");
        when(customers.me(anyString())).thenReturn(new CustomerView(OWNER));
        when(customers.eligibility(anyString())).thenReturn(new CustomerEligibilityView(OWNER, true, true));
        when(catalogue.getPublished(eventId)).thenReturn(new EventView(eventId, "Concert",
                Instant.now().plusSeconds(7200), BigDecimal.TEN, 100, "PUBLISHED",
                List.of(tier(standard, "Standard"), tier(vip, "VIP"))));
        job = new BookingInventoryJob(bookings, references, service, compensation, Duration.ofDays(7));
    }

    @AfterEach void neverCallsEventInsideATransaction() {
        assertThat(event.calledInsideTransaction).isFalse();
    }

    // --- Creation ---

    @Test void persistsTheBookingIdSentToEventAfterRecordingTheIntent() {
        List<HoldState> seenByEvent = new ArrayList<>();
        event.beforeHold = () -> references.findAll().forEach(line -> seenByEvent.add(line.getState()));

        BookingResponse created = create("a0");

        assertThat(seenByEvent).containsExactly(HoldState.REQUESTED);
        assertThat(event.all()).singleElement()
                .satisfies(hold -> assertThat(hold.request.bookingId()).isEqualTo(created.id()));
        assertThat(bookings.findById(created.id())).isPresent();
        HoldReference line = onlyLine(created.id());
        assertThat(line.getState()).isEqualTo(HoldState.HELD);
        assertThat(line.getHoldId()).isEqualTo(created.lines().getFirst().inventoryHoldId());
        assertThat(line.getNextAttemptAt()).isNull();
    }

    @Test void databaseRefusalAfterTheHoldReleasesTheSeats() {
        event.title = null; // event_title is NOT NULL, so the flush fails for real

        assertThatThrownBy(() -> create("flush")).isInstanceOf(DataIntegrityViolationException.class);

        assertNothingBookedAndSeatsBack();
    }

    @Test void commitFailureAfterTheHoldReleasesTheSeats() {
        event.afterHold = () -> FAIL_BEFORE_COMMIT.set(true);

        assertThatThrownBy(() -> create("commit")).hasMessage("commit refused");

        assertNothingBookedAndSeatsBack();
    }

    @Test void lostCommitAcknowledgementKeepsTheBookingAndItsHold() {
        event.afterHold = () -> FAIL_AFTER_COMMIT.set(true);

        BookingResponse created = create("ack");

        assertThat(bookings.findById(created.id())).isPresent();
        assertThat(onlyLine(created.id()).getState()).isEqualTo(HoldState.HELD);
        assertThat(event.count("release")).isZero();
    }

    @Test void refusedHoldLeavesNothingToCompensate() {
        event.capacity = 0;

        assertThatThrownBy(() -> create("full"));

        assertThat(references.findAll()).singleElement()
                .satisfies(line -> assertThat(line.getState()).isEqualTo(HoldState.REJECTED));
        assertThat(event.count("release")).isZero();
    }

    @Test void secondLineRefusalReleasesTheFirstLine() {
        event.capacity = 2;

        assertThatThrownBy(() -> service.create(new CreateBookingRequest(null, eventId, null, null, "two",
                List.of(new CreateBookingRequest.LineRequest(standard, 2),
                        new CreateBookingRequest.LineRequest(vip, 1))), OWNER, true));

        assertThat(references.findAll()).extracting(HoldReference::getState)
                .containsExactlyInAnyOrder(HoldState.RELEASED, HoldState.REJECTED);
        assertThat(event.available()).isEqualTo(2);
    }

    @Test void missingServiceTokenStopsBeforeAnyHold() {
        when(tokens.authorizationHeader()).thenThrow(new ServiceTokenUnavailableException());

        assertThatThrownBy(() -> create("token")).isInstanceOf(ServiceTokenUnavailableException.class);

        assertThat(references.count()).isZero();
        assertThat(event.calls).isEmpty();
    }

    @Test void tooLongKeyIsRefusedBeforeAnyHold() {
        assertThatThrownBy(() -> create("k".repeat(256))).isInstanceOf(BusinessRuleException.class);
        assertThat(event.calls).isEmpty();
        assertThat(create("k".repeat(255)).status()).isEqualTo(BookingStatus.PENDING);
    }

    @Test void sameKeyCanBeRetriedAfterAFailure() {
        event.afterHold = () -> FAIL_BEFORE_COMMIT.set(true);
        assertThatThrownBy(() -> create("again"));
        event.afterHold = () -> { };

        BookingResponse created = create("again");

        assertThat(created.status()).isEqualTo(BookingStatus.PENDING);
        assertThat(event.all()).hasSize(2);
        assertThat(event.all().get(0).key).isNotEqualTo(event.all().get(1).key);
        assertThat(event.available()).isEqualTo(99);
    }

    @Test void twoCustomersCanUseTheSameKeyOnTheSameEvent() {
        UUID first = create("shared").id();
        UUID second = service.create(request("shared"), 8L, true).id();
        assertThat(second).isNotEqualTo(first);
        assertThat(bookings.count()).isEqualTo(2);
    }

    // --- Compensation ---

    @Test void releaseTimeoutIsKeptThenResumedOnce() {
        event.afterHold = () -> { FAIL_BEFORE_COMMIT.set(true); event.down = true; };
        assertThatThrownBy(() -> create("release-timeout")).hasMessage("commit refused");

        assertThat(bookings.count()).isZero();
        HoldReference pending = references.findAll().getFirst();
        assertThat(pending.getState()).isEqualTo(HoldState.RELEASE_PENDING);
        assertThat(pending.getAttempts()).isEqualTo(1);
        assertThat(pending.getLastError()).isEqualTo("TIMEOUT");

        event.down = false;
        runJob(Instant.now()); // still leased
        assertThat(event.count("release")).isEqualTo(1);
        runJob(in(Duration.ofMinutes(1)));
        assertThat(references.findAll().getFirst().getState()).isEqualTo(HoldState.RELEASED);
        assertThat(event.available()).isEqualTo(100);
        runJob(in(Duration.ofHours(1)));
        assertThat(event.count("release")).isEqualTo(2);
    }

    @Test void outagePastTheHoldDeadlineIsRecordedAsExpiredNotReleased() {
        event.afterHold = () -> { FAIL_BEFORE_COMMIT.set(true); event.down = true; };
        assertThatThrownBy(() -> create("outage"));

        runJob(in(Duration.ofMinutes(17)));

        assertThat(references.findAll().getFirst().getState()).isEqualTo(HoldState.EXPIRED);
    }

    @Test void holdCreatedDespiteATimeoutIsFoundAgainAndReleased() {
        event.holdAnswersTooLate = true;
        assertThatThrownBy(() -> create("late"));
        assertThat(event.available()).isEqualTo(99);
        assertThat(references.findAll().getFirst().getHoldId()).isNull();

        event.holdAnswersTooLate = false;
        runJob(in(Duration.ofSeconds(11)));

        assertThat(event.all()).hasSize(1);
        HoldReference line = references.findAll().getFirst();
        assertThat(line.getHoldId()).isEqualTo(event.all().getFirst().id);
        assertThat(line.getState()).isEqualTo(HoldState.RELEASED);
        assertThat(event.available()).isEqualTo(100);
    }

    @Test void unknownHoldExpiresEvenWithoutServiceToken() {
        event.holdAnswersTooLate = true;
        assertThatThrownBy(() -> create("no-token"));
        when(tokens.authorizationHeader()).thenThrow(new ServiceTokenUnavailableException());

        runJobFor(Duration.ofMinutes(27), Instant.now());

        assertThat(references.findAll().getFirst().getState()).isEqualTo(HoldState.EXPIRED);
    }

    @ParameterizedTest @ValueSource(ints = {500, 503})
    void serverErrorOnHoldIsNotARefusal(int answer) {
        event.holdFailsAfterCreating = answer;
        assertThatThrownBy(() -> create("server-error"));
        HoldReference unknown = references.findAll().getFirst();
        assertThat(unknown.getState()).isEqualTo(HoldState.RELEASE_PENDING);
        assertThat(unknown.getLastError()).isEqualTo("HTTP_" + answer);
        assertThat(event.available()).isEqualTo(99);

        event.holdFailsAfterCreating = 0;
        runJob(in(Duration.ofSeconds(11)));

        assertThat(references.findAll().getFirst().getState()).isEqualTo(HoldState.RELEASED);
        assertThat(event.available()).isEqualTo(100);
    }

    @Test void openCircuitMeansNoHoldWasRequested() {
        doThrow(new NoFallbackAvailableException("No fallback available.", CallNotPermittedException
                .createCallNotPermittedException(CircuitBreaker.ofDefaults("event"))))
                .when(inventory).hold(any(), any(), any(), any());

        assertThatThrownBy(() -> create("open"));
        runJob(in(Duration.ofMinutes(3)));

        HoldReference line = references.findAll().getFirst();
        assertThat(line.getState()).isEqualTo(HoldState.REJECTED);
        assertThat(line.getLastError()).isEqualTo("CIRCUIT_OPEN");
        assertThat(event.calls).isEmpty();
    }

    @Test void unknownHoldIsNeverRecreatedNearTheEndAndEventuallyExpires() {
        event.holdAnswersTooLate = true;
        assertThatThrownBy(() -> create("lost"));

        runJob(in(Duration.ofMinutes(11)));
        assertThat(event.count("hold")).isEqualTo(1);
        assertThat(references.findAll().getFirst().getState()).isEqualTo(HoldState.RELEASE_PENDING);
        runJob(in(Duration.ofMinutes(27)));
        assertThat(references.findAll().getFirst().getState()).isEqualTo(HoldState.EXPIRED);
    }

    @Test void crashBetweenHoldAndSaveIsResumedAndALateSaveIsRefused() {
        // The job runs while the request is stuck after its hold, long after the creation lease.
        event.afterHold = () -> {
            event.afterHold = () -> { };
            runJob(in(Duration.ofMinutes(3)));
        };

        assertThatThrownBy(() -> create("stuck")).isInstanceOf(BusinessRuleException.class);

        assertNothingBookedAndSeatsBack();
    }

    @Test void conflictOnReleaseWithoutPaymentIsNeverReportedAsReleased() {
        event.releaseConflicts = true;
        UUID id = create("conflict").id();
        service.cancel(id, OWNER);
        Instant now = Instant.now();
        for (int i = 0; i < 25; i++) {
            now = now.plus(Duration.ofMinutes(11));
            runJob(now);
            assertThat(onlyLine(id).getState()).isIn(HoldState.RELEASE_PENDING, HoldState.FAILED);
        }
        HoldReference line = onlyLine(id);
        assertThat(line.getState()).isEqualTo(HoldState.FAILED);
        assertThat(line.getAttempts()).isEqualTo(20);
        assertThat(event.count("release")).isEqualTo(20);
        assertThat(service.getHold(id, OWNER).holdState()).isEqualTo(HoldState.RELEASE_PENDING);
    }

    // --- Cancellation and expiry ---

    @Test void repeatedCancellationReleasesOnce() throws Exception {
        UUID id = create("cancel").id();

        for (int i = 0; i < 2; i++)
            mvc.perform(post("/api/v1/bookings/{id}/cancel", id).with(client())).andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("CANCELLED"));

        assertThat(event.count("release")).isEqualTo(1);
        assertThat(event.available()).isEqualTo(100);
        assertThat(onlyLine(id).getState()).isEqualTo(HoldState.RELEASED);
    }

    @Test void cancellationSucceedsWhileEventIsDownAndSaysTheReleaseIsPending() throws Exception {
        UUID id = create("cancel-down").id();
        event.down = true;

        mvc.perform(post("/api/v1/bookings/{id}/cancel", id).with(client())).andExpect(status().isOk());

        mvc.perform(get("/api/v1/bookings/{id}/hold", id).with(client())).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"))
                .andExpect(jsonPath("$.holdState").value("RELEASE_PENDING"))
                .andExpect(jsonPath("$.payable").value(false));
    }

    @Test void unpaidBookingExpiresForTheCustomerBeforeTheJobThenGivesItsSeatsBack() throws Exception {
        UUID id = create("overdue").id();
        // Only Booking's deadline has passed, to prove that the job really releases the hold.
        jdbc.update("update simple_bookings set expires_at = ?", Timestamp.from(Instant.now().minusSeconds(5)));

        mvc.perform(get("/api/v1/bookings/{id}", id).with(client()))
                .andExpect(jsonPath("$.status").value("EXPIRED"));
        mvc.perform(get("/api/v1/bookings/{id}/hold", id).with(client()))
                .andExpect(jsonPath("$.status").value("EXPIRED"))
                .andExpect(jsonPath("$.holdState").value("EXPIRED"))
                .andExpect(jsonPath("$.payable").value(false));
        mvc.perform(get("/internal/v1/bookings/{id}/payable", id).with(internal())).andExpect(status().isNotFound());
        mvc.perform(post("/internal/v1/bookings/{id}/confirm", id).param("paymentId", UUID.randomUUID().toString())
                .with(internal())).andExpect(status().isConflict());
        mvc.perform(post("/api/v1/bookings/{id}/cancel", id).with(client())).andExpect(status().isConflict());
        assertThat(event.count("commit")).isZero();

        runJob(Instant.now());

        assertThat(stored(id).getStatus()).isEqualTo(BookingStatus.EXPIRED);
        assertThat(onlyLine(id).getState()).isEqualTo(HoldState.RELEASED);
        assertThat(event.available()).isEqualTo(100);
        service.expire(id);
        assertThat(event.count("release")).isEqualTo(1);
    }

    @Test void bookingCreatedBeforeHoldReferencesIsReleasedToo() {
        UUID id = create("legacy").id();
        references.deleteAll();
        assertThat(service.getHold(id, OWNER).holdState()).isEqualTo(HoldState.HELD);

        service.cancel(id, OWNER);

        assertThat(onlyLine(id).getState()).isEqualTo(HoldState.RELEASED);
        assertThat(event.available()).isEqualTo(100);
    }

    // --- Confirmation ---

    @Test void partialConfirmationIsResumedWithTheSamePaymentOnly() throws Exception {
        UUID id = createTwoLines("partial").id();
        UUID paymentId = UUID.randomUUID();
        event.failingCommit = 1;

        mvc.perform(post("/internal/v1/bookings/{id}/confirm", id).param("paymentId", paymentId.toString())
                .with(internal())).andExpect(status().isServiceUnavailable());
        mvc.perform(get("/api/v1/bookings/{id}/hold", id).with(client()))
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.holdState").value("COMMITTING"))
                .andExpect(jsonPath("$.payable").value(false));
        assertThatThrownBy(() -> service.confirm(id, UUID.randomUUID())).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> service.cancel(id, OWNER)).isInstanceOf(BusinessRuleException.class);
        assertThatThrownBy(() -> service.expire(id)).isInstanceOf(BusinessRuleException.class);

        runJob(in(Duration.ofMinutes(2)));

        assertThat(stored(id).getStatus()).isEqualTo(BookingStatus.CONFIRMED);
        assertThat(states(id)).containsOnly(HoldState.COMMITTED);
        assertThat(event.available()).isEqualTo(98);
        assertThat(service.confirm(id, paymentId).status()).isEqualTo(BookingStatus.CONFIRMED);
        assertThatThrownBy(() -> service.confirm(id, UUID.randomUUID())).isInstanceOf(IllegalStateException.class);
    }

    @Test void partialConfirmationPastTheDeadlineIsUndone() {
        UUID id = createTwoLines("partial-expired").id();
        event.failingCommit = 1;
        assertThatThrownBy(() -> service.confirm(id, UUID.randomUUID()));
        makeOverdue();

        runJob(in(Duration.ofMinutes(2)));

        assertThat(stored(id).getStatus()).isEqualTo(BookingStatus.EXPIRED);
        assertThat(event.all()).extracting(hold -> hold.state)
                .containsExactly(FakeEventInventory.State.REVERSED, FakeEventInventory.State.RELEASED);
        assertThat(states(id)).containsOnly(HoldState.RELEASED);
        assertThat(event.available()).isEqualTo(100);
    }

    @Test void possiblyCommittedHoldIsNotDeclaredExpiredDuringAnOutage() {
        UUID id = createTwoLines("reverse-outage").id();
        event.failingCommit = 1;
        assertThatThrownBy(() -> service.confirm(id, UUID.randomUUID()));
        makeOverdue();
        event.afterHold = () -> { };
        doAnswer(call -> { throw FakeEventInventory.timeout(); }).when(inventory).release(any(), any(), any());

        runJob(in(Duration.ofMinutes(2)));
        runJob(in(Duration.ofHours(1)));

        assertThat(states(id)).containsOnly(HoldState.RELEASE_PENDING);
    }

    @Test void confirmationSurvivesALongOutageThenFinishesAlone(CapturedOutput output) {
        UUID id = createTwoLines("long-outage").id();
        event.failingCommit = 1;
        assertThatThrownBy(() -> service.confirm(id, UUID.randomUUID()));
        event.down = true;

        Instant back = runJobFor(Duration.ofHours(8), Instant.now());
        assertThat(states(id)).containsOnly(HoldState.COMMITTING);
        assertThat(output.getOut().split("Hold confirmation still failing", -1)).hasSize(2); // logged once

        event.down = false;
        runJobFor(Duration.ofMinutes(11), back);

        assertThat(stored(id).getStatus()).isEqualTo(BookingStatus.CONFIRMED);
        assertThat(states(id)).containsOnly(HoldState.COMMITTED);
    }

    @Test void confirmationRefusedAfterALongOutageIsUndoneAlone() {
        UUID id = createTwoLines("long-outage-expired").id();
        event.failingCommit = 1;
        assertThatThrownBy(() -> service.confirm(id, UUID.randomUUID()));
        event.down = true;
        Instant back = runJobFor(Duration.ofHours(8), Instant.now());
        event.down = false;
        makeOverdue();

        runJobFor(Duration.ofMinutes(11), back);

        assertThat(stored(id).getStatus()).isEqualTo(BookingStatus.EXPIRED);
        assertThat(states(id)).containsOnly(HoldState.RELEASED);
        assertThat(event.available()).isEqualTo(100);
    }

    @Test void possiblyCommittedHoldIsReleasedEvenAfterALongOutage(CapturedOutput output) {
        UUID id = createTwoLines("long-release").id();
        event.failingCommit = 1;
        assertThatThrownBy(() -> service.confirm(id, UUID.randomUUID()));
        makeOverdue();
        doAnswer(call -> { throw FakeEventInventory.timeout(); }).when(inventory).release(any(), any(), any());

        Instant back = runJobFor(Duration.ofHours(8), in(Duration.ofMinutes(2)));
        assertThat(states(id)).containsOnly(HoldState.RELEASE_PENDING);
        assertThat(output.getOut().split("Hold release still failing", -1)).hasSize(3); // once per line

        doAnswer(delegatesTo(event)).when(inventory).release(any(), any(), any());
        runJobFor(Duration.ofMinutes(11), back);
        assertThat(states(id)).containsOnly(HoldState.RELEASED);
        assertThat(event.available()).isEqualTo(100);
    }

    // --- Concurrency ---

    @Test void twentyRequestsForFiveSeatsProduceFiveBookings() throws Exception {
        event.capacity = 5;
        List<Callable<BookingResponse>> requests = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            String key = "crowd-" + i;
            requests.add(() -> create(key));
        }

        List<BookingResponse> created = succeeded(together(requests));

        assertThat(created).hasSize(5);
        assertThat(bookings.count()).isEqualTo(5);
        assertThat(references.findAll()).filteredOn(line -> line.getState() == HoldState.HELD)
                .extracting(HoldReference::getBookingId)
                .containsExactlyInAnyOrderElementsOf(created.stream().map(BookingResponse::id).toList());
        assertThat(event.available()).isZero();
    }

    @Test void simultaneousPostsWithTheSameKeyKeepOneBookingAndOneHold() throws Exception {
        List<BookingResponse> created = succeeded(together(List.of(
                () -> create("double"), () -> create("double"), () -> create("double"), () -> create("double"))));

        assertThat(created).hasSize(4).extracting(BookingResponse::id).containsOnly(created.getFirst().id());
        assertThat(bookings.count()).isEqualTo(1);
        assertThat(event.available()).isEqualTo(99);
    }

    @Test void repeatedPostForTheLastSeatWaitsForTheFirstOne() throws Exception {
        event.capacity = 1;
        CountDownLatch refused = new CountDownLatch(1);
        doAnswer(call -> {
            try {
                InventoryHoldView hold = event.hold(call.getArgument(0), call.getArgument(1), call.getArgument(2), call.getArgument(3));
                assertThat(refused.await(10, TimeUnit.SECONDS)).isTrue();
                Thread.sleep(150); // the winner is slow to save
                return hold;
            } catch (NoFallbackAvailableException soldOut) {
                refused.countDown();
                throw soldOut;
            }
        }).when(inventory).hold(any(), any(), any(), any());

        List<BookingResponse> created = succeeded(together(List.of(() -> create("last"), () -> create("last"))));

        assertThat(created).hasSize(2).extracting(BookingResponse::id).containsOnly(created.getFirst().id());
    }

    @Test void simultaneousLocalCancellationsGiveTheSeatBackOnce() {
        service.create(new CreateBookingRequest(null, eventId, null, 2, "other", null), 9L, true);
        UUID id = service.create(request("local"), OWNER, false).id();
        AtomicBoolean interleaved = new AtomicBoolean();
        // The other cancellation completes after this one read the booking and before it reads the seats.
        doAnswer(call -> {
            if (interleaved.compareAndSet(false, true))
                together(List.of(() -> service.cancel(id, OWNER))).forEach(result ->
                        assertThat(result).isInstanceOf(BookingResponse.class));
            return Optional.ofNullable(entityManager.find(SeatInventory.class, eventId));
        }).when(seats).findById(eventId);

        assertThat(service.cancel(id, OWNER).status()).isEqualTo(BookingStatus.CANCELLED);

        assertThat(interleaved).isTrue();
        assertThat(reservedLocally()).isEqualTo(2);
    }

    @Test void cancelAndConfirmTogetherEndInOneConsistentState() throws Exception {
        for (int round = 0; round < 10; round++) {
            UUID id = create("race-" + round).id();
            int before = event.available();

            together(List.of(() -> service.cancel(id, OWNER), () -> service.confirm(id, UUID.randomUUID())));

            BookingStatus status = stored(id).getStatus();
            assertThat(status).isIn(BookingStatus.CANCELLED, BookingStatus.CONFIRMED);
            boolean cancelled = status == BookingStatus.CANCELLED;
            assertThat(onlyLine(id).getState()).isEqualTo(cancelled ? HoldState.RELEASED : HoldState.COMMITTED);
            assertThat(event.available()).isEqualTo(cancelled ? before + 1 : before);
        }
    }

    @Test void twoInstancesResumeAReleaseOnce() throws Exception {
        event.afterHold = () -> { FAIL_BEFORE_COMMIT.set(true); event.down = true; };
        assertThatThrownBy(() -> create("instances"));
        event.down = false;
        event.calls.clear();
        Callable<Void> run = () -> { runJob(in(Duration.ofMinutes(1))); return null; };

        assertThat(together(List.of(run, run, run))).allMatch(result -> !(result instanceof Exception));

        assertThat(event.count("release")).isEqualTo(1);
        assertThat(event.available()).isEqualTo(100);
    }

    // --- Job ---

    @Test void settledReferencesWithoutBookingArePurgedAfterTheRetention() {
        event.capacity = 0;
        assertThatThrownBy(() -> create("refused")); // REJECTED
        event.capacity = 100;
        event.afterHold = () -> FAIL_BEFORE_COMMIT.set(true);
        assertThatThrownBy(() -> create("released")); // RELEASED, never attached
        event.afterHold = () -> { };
        UUID cancelled = create("cancelled").id();
        service.cancel(cancelled, OWNER); // RELEASED, attached
        UUID confirmed = create("confirmed").id();
        service.confirm(confirmed, UUID.randomUUID());
        HoldReference failed = new HoldReference(UUID.randomUUID(), 0, eventId, standard, 1, "failed", Instant.now(), null);
        failed.moveTo(HoldState.RELEASE_PENDING, null, Instant.now());
        failed.fail(Instant.now());
        references.saveAndFlush(failed);

        runJob(in(Duration.ofDays(6)));
        assertThat(references.count()).isEqualTo(5);
        runJob(in(Duration.ofDays(8)));

        assertThat(references.findAll()).extracting(HoldReference::getBookingId)
                .containsExactlyInAnyOrder(cancelled, confirmed, failed.getBookingId());
    }

    @Test void paidConfirmationIsNotDelayedByABacklogOfReleases() {
        UUID id = create("paid").id();
        event.failingCommit = 0;
        assertThatThrownBy(() -> service.confirm(id, UUID.randomUUID()));
        create("unpaid");
        jdbc.update("update simple_bookings set expires_at = ? where confirmation_payment_id is null",
                Timestamp.from(Instant.now().minusSeconds(5)));
        Instant longAgo = Instant.now().minusSeconds(60);
        for (int i = 0; i < 60; i++) references.save(new HoldReference(UUID.randomUUID(), 0, eventId, standard, 1,
                "backlog-" + i, longAgo, longAgo));
        event.calls.clear();

        runJob(in(Duration.ofMinutes(2)));

        assertThat(event.calls.getFirst()).isEqualTo("commit");
        assertThat(stored(id).getStatus()).isEqualTo(BookingStatus.CONFIRMED);
    }

    @Test void bookingsThatCannotExpireDoNotStarveTheOthers() {
        UUID broken = UUID.randomUUID();
        seats.saveAndFlush(new SeatInventory(broken, 100));
        for (int i = 0; i < 1100; i++) {
            Booking stuck = new Booking(OWNER, broken, "Broken", 1, BigDecimal.TEN, "stuck-" + i,
                    Instant.now().minusSeconds(8000));
            stuck.addLine(broken, broken, null, 1, BigDecimal.TEN, "Broken", "Standard");
            bookings.save(stuck); // nothing reserved: giving its seat back always fails
        }
        UUID victim = create("victim").id();
        jdbc.update("update simple_bookings set expires_at = ? where idempotency_key = 'victim'",
                Timestamp.from(Instant.now().minusSeconds(5)));

        for (int pass = 0; pass < 3; pass++) runJob(Instant.now());

        assertThat(stored(victim).getStatus()).isEqualTo(BookingStatus.EXPIRED);
        assertThat(states(victim)).containsOnly(HoldState.RELEASED);
    }

    @Test void expiringADemoFixtureGivesBackNoSeat() {
        service.create(new CreateBookingRequest(null, eventId, null, 2, "local", null), 9L, true);
        insertFixture(eventId, "fixture-booking-001");

        runJob(Instant.now());

        assertThat(jdbc.queryForObject("select status from simple_bookings where idempotency_key = 'fixture-booking-001'",
                String.class)).isEqualTo("EXPIRED");
        assertThat(reservedLocally()).isEqualTo(2);
    }

    @Test void leaseStartsWhenTheLineIsClaimedNotWhenThePassStarted() {
        Instant due = Instant.now();
        for (int i = 0; i < 2; i++) references.save(new HoldReference(UUID.randomUUID(), 0, eventId, standard, 1,
                "slow-" + i, due, due.plusSeconds(i)));
        MutableClock clock = new MutableClock(due.plusSeconds(10));
        doAnswer(call -> {
            boolean first = event.count("release") == 0;
            // Another instance wakes up while the second release is in progress.
            if (!first) runJob(clock.instant());
            event.release(call.getArgument(0), call.getArgument(1), call.getArgument(2));
            if (first) clock.now = clock.now.plusSeconds(60); // the first release was slow
            return null;
        }).when(inventory).release(any(), any(), any());

        runJob(clock);

        assertThat(event.count("release")).isEqualTo(2);
    }

    // --- Public view ---

    @Test void holdViewBelongsToTheOwnerAndHidesInternals() throws Exception {
        UUID id = create("view").id();
        String route = "/api/v1/bookings/{id}/hold";

        String body = mvc.perform(get(route, id).with(client())).andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(6))
                .andExpect(jsonPath("$.bookingId").value(id.toString()))
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.holdState").value("HELD"))
                .andExpect(jsonPath("$.payable").value(true))
                .andExpect(jsonPath("$.expiresAt").isNotEmpty())
                .andExpect(jsonPath("$.serverTime").isNotEmpty())
                .andReturn().getResponse().getContentAsString();
        assertThat(body).doesNotContain("holdId", "attempts", "lastError");

        when(customers.me(anyString())).thenReturn(new CustomerView(8L));
        mvc.perform(get(route, id).with(client())).andExpect(status().isNotFound());
        mvc.perform(post("/api/v1/bookings/{id}/cancel", id).with(client())).andExpect(status().isNotFound());
        assertThat(stored(id).getStatus()).isEqualTo(BookingStatus.PENDING);
        mvc.perform(get(route, id)).andExpect(status().isUnauthorized());
        mvc.perform(get(route, id).with(jwt())).andExpect(status().isForbidden());
        mvc.perform(get(route, "not-a-uuid").with(client())).andExpect(status().isBadRequest());
    }

    @Test void localInventoryHasNoHoldState() {
        UUID id = service.create(request("local"), OWNER, false).id();
        assertThat(service.getHold(id, OWNER).holdState()).isNull();
        assertThat(service.getHold(id, OWNER).payable()).isTrue();
        service.cancel(id, OWNER);
        service.cancel(id, OWNER);
        assertThat(jdbc.queryForObject("select reserved from seat_inventory", Integer.class)).isZero();
    }

    @Test void fakeEventAnswersARepeatedCommitAfterAReversalLikeTheRealOne() {
        UUID hold = create("fake").lines().getFirst().inventoryHoldId();
        InventoryCommitRequest payment = new InventoryCommitRequest(event.all().getFirst().request.bookingId(), UUID.randomUUID());
        event.commit(eventId, hold, "", "key", payment);
        event.reverseCommit(eventId, hold, "", payment);
        event.commit(eventId, hold, "", "key", payment); // InventoryService answers 204 and changes nothing
        assertThat(event.available()).isEqualTo(100);
    }

    @Test void createsThroughTheApi() throws Exception {
        mvc.perform(post("/api/v1/bookings").with(client()).header("Idempotency-Key", "api")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"eventId\":\"%s\",\"tierId\":\"%s\",\"quantity\":1}".formatted(eventId, standard)))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.status").value("PENDING"));
    }

    // --- Helpers ---

    private void runJob(Instant now) { job.runOnce(Clock.fixed(now, ZoneOffset.UTC)); }
    private void runJob(Clock clock) { job.runOnce(clock); }

    /** Runs the job on its real schedule for a while. */
    private Instant runJobFor(Duration duration, Instant from) {
        Instant now = from;
        while (now.isBefore(from.plus(duration))) runJob(now = now.plusSeconds(30));
        return now;
    }

    /** What DemoFixtureLoader inserts: an unpaid booking that never reserved a seat. */
    private void insertFixture(UUID event, String key) {
        bookings.saveAndFlush(new Booking(1L, event, "Fixture", 2, BigDecimal.TEN, key,
                Instant.now().minusSeconds(8000)));
    }

    private int reservedLocally() { return jdbc.queryForObject("select reserved from seat_inventory", Integer.class); }

    private BookingResponse create(String key) { return service.create(request(key), OWNER, true); }

    private BookingResponse createTwoLines(String key) {
        return service.create(new CreateBookingRequest(null, eventId, null, null, key,
                List.of(new CreateBookingRequest.LineRequest(standard, 1),
                        new CreateBookingRequest.LineRequest(vip, 1))), OWNER, true);
    }

    private CreateBookingRequest request(String key) {
        return new CreateBookingRequest(eventId, standard, 1, key);
    }

    private void assertNothingBookedAndSeatsBack() {
        assertThat(bookings.count()).isZero();
        assertThat(references.findAll()).singleElement()
                .satisfies(line -> assertThat(line.getState()).isEqualTo(HoldState.RELEASED));
        assertThat(event.available()).isEqualTo(event.capacity);
    }

    private void makeOverdue() {
        Timestamp past = Timestamp.from(Instant.now().minusSeconds(120));
        jdbc.update("update simple_bookings set expires_at = ?", past);
        jdbc.update("update inventory_hold_reference set hold_expires_at = ?", past);
        event.expireAll();
    }

    private Booking stored(UUID id) { return bookings.findById(id).orElseThrow(); }
    private HoldReference onlyLine(UUID id) {
        List<HoldReference> lines = references.findByBookingIdOrderByLineNo(id);
        assertThat(lines).hasSize(1);
        return lines.getFirst();
    }
    private List<HoldState> states(UUID id) {
        return references.findByBookingIdOrderByLineNo(id).stream().map(HoldReference::getState).toList();
    }
    private static Instant in(Duration delay) { return Instant.now().plus(delay); }

    private static EventView.TierView tier(UUID id, String name) {
        return new EventView.TierView(id, name, BigDecimal.TEN, 100, 10, null, null);
    }

    private static RequestPostProcessor client() {
        return jwt().authorities(new SimpleGrantedAuthority("ROLE_CLIENT"));
    }

    private static RequestPostProcessor internal() {
        return jwt().authorities(new SimpleGrantedAuthority("SCOPE_booking:internal"));
    }

    /** Starts every call at the same moment; a failed call is returned as its exception. */
    private static List<Object> together(List<? extends Callable<?>> calls) throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        try (ExecutorService pool = Executors.newFixedThreadPool(calls.size())) {
            List<Future<Object>> futures = new ArrayList<>();
            for (Callable<?> call : calls) {
                futures.add(pool.submit(() -> {
                    start.await();
                    try { return call.call(); } catch (RuntimeException failure) { return failure; }
                }));
            }
            start.countDown();
            List<Object> results = new ArrayList<>();
            for (Future<Object> future : futures) results.add(future.get(30, TimeUnit.SECONDS));
            return results;
        }
    }

    private static List<BookingResponse> succeeded(List<Object> results) {
        return results.stream().filter(BookingResponse.class::isInstance).map(BookingResponse.class::cast).toList();
    }

    private static final class MutableClock extends Clock {
        volatile Instant now;
        MutableClock(Instant now) { this.now = now; }
        @Override public Instant instant() { return now; }
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
    }
}
