package com.example.booking_service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.example.booking_service.client.EventCatalogueFeignClient;
import com.example.booking_service.client.EventInventoryFeignClient;
import com.example.booking_service.client.ServiceTokenProvider;
import com.example.booking_service.client.dto.EventView;
import com.example.booking_service.client.dto.InventoryHoldView;
import com.example.booking_service.dto.BookingResponse;
import com.example.booking_service.dto.CreateBookingRequest;
import com.example.booking_service.entities.BookingStatus;
import com.example.booking_service.events.OutboxPublisher;
import com.example.booking_service.repos.BookingRepo;
import com.example.booking_service.repos.HoldReferenceRepo;
import com.example.booking_service.repos.OutboxEventRepo;
import com.example.booking_service.repos.ProcessedPaymentEventRepo;
import com.example.booking_service.service.BookingService;
import com.ticketflow.kafka.constants.KafkaTopics;
import com.ticketflow.kafka.model.DomainEvent;
import com.ticketflow.kafka.validation.DomainEventValidator;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.test.EmbeddedKafkaBroker;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.kafka.test.utils.KafkaTestUtils;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:booking_kafka_it;DB_CLOSE_DELAY=-1",
        "ticketflow.booking.distributed-inventory=true",
        "ticketflow.booking.outbox.enabled=true",
        "ticketflow.booking.outbox.delay=PT0.2S",
        "ticketflow.booking.payment-consumer.enabled=true",
        "spring.kafka.consumer.group-id=booking-service-it",
        "spring.kafka.consumer.auto-offset-reset=earliest"
})
@ActiveProfiles("test")
@EmbeddedKafka(
        partitions = 3,
        topics = {KafkaTopics.PAYMENT, KafkaTopics.BOOKING},
        bootstrapServersProperty = "spring.kafka.bootstrap-servers"
)
class BookingReliableConfirmationIT {

    @Autowired private KafkaTemplate<String, String> kafka;
    @Autowired private EmbeddedKafkaBroker broker;
    @Autowired private BookingService bookingService;
    @Autowired private BookingRepo bookings;
    @Autowired private HoldReferenceRepo holdReferences;
    @Autowired private OutboxEventRepo outboxEvents;
    @Autowired private ProcessedPaymentEventRepo processedPaymentEvents;
    @Autowired private OutboxPublisher outboxPublisher;
    @Autowired private DomainEventValidator validator;
    @Autowired private JsonMapper json;

    @MockitoBean private EventCatalogueFeignClient eventCatalogue;
    @MockitoBean private EventInventoryFeignClient eventInventory;
    @MockitoBean private ServiceTokenProvider tokenProvider;

    @BeforeEach
    void setUp() {
        outboxEvents.deleteAll();
        processedPaymentEvents.deleteAll();
        holdReferences.deleteAll();
        bookings.deleteAll();
        when(tokenProvider.authorizationHeader()).thenReturn("Bearer it-token");
    }

    private BookingResponse createDistributedBooking(UUID eventId, UUID tierId) {
        UUID holdId = UUID.randomUUID();
        Instant future = Instant.now().plus(1, ChronoUnit.DAYS);
        when(eventCatalogue.getPublished(eventId)).thenReturn(new EventView(
                eventId,
                "Festival",
                future,
                BigDecimal.valueOf(75),
                200,
                "PUBLISHED",
                List.of(new EventView.TierView(tierId, "GA", BigDecimal.valueOf(75), 200, 10, null, null))
        ));
        when(eventInventory.hold(eq(eventId), anyString(), anyString(), any()))
                .thenReturn(new InventoryHoldView(
                        holdId, eventId, tierId, "Festival", 3,
                        BigDecimal.valueOf(75), BigDecimal.valueOf(225), "EUR",
                        Instant.now().plusSeconds(600)));

        return bookingService.create(
                new CreateBookingRequest(7L, eventId, tierId, 3, "it-idem-" + UUID.randomUUID(), null),
                7L,
                true
        );
    }

    @Test
    void endToEndPaymentSucceededConfirmsAndPublishesValidBookingConfirmedWithCorrelation() throws Exception {
        UUID eventId = UUID.randomUUID();
        UUID tierId = UUID.randomUUID();
        BookingResponse created = createDistributedBooking(eventId, tierId);
        UUID paymentId = UUID.randomUUID();
        UUID correlationId = UUID.randomUUID();
        var paymentEvent = DomainEvent.create(
                "PaymentSucceeded",
                paymentId,
                correlationId,
                Map.of("paymentId", paymentId.toString(), "bookingId", created.id().toString())
        );

        kafka.send(KafkaTopics.PAYMENT, paymentId.toString(), json.writeValueAsString(paymentEvent))
                .get(10, TimeUnit.SECONDS);

        Awaitility.await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> {
            assertThat(bookings.findById(created.id()).orElseThrow().getStatus())
                    .isEqualTo(BookingStatus.CONFIRMED);
            assertThat(outboxEvents.findAll())
                    .singleElement()
                    .satisfies(out -> assertThat(out.getSentAt()).isNotNull());
        });

        List<ConsumerRecord<String, String>> records = pollTopicForKey(KafkaTopics.BOOKING, created.id().toString(), 1);
        assertThat(records).hasSize(1);
        String body = records.getFirst().value();
        validator.validate(body);
        JsonNode root = json.readTree(body);
        assertThat(root.get("eventType").asString()).isEqualTo("BookingConfirmed");
        assertThat(root.get("correlationId").asString()).isEqualTo(correlationId.toString());
        assertThat(root.get("payload").get("bookingId").asString()).isEqualTo(created.id().toString());
        assertThat(root.get("payload").get("quantity").asInt()).isEqualTo(3);

        // Sending duplicate eventId does not re-commit Event or emit another BookingConfirmed
        kafka.send(KafkaTopics.PAYMENT, paymentId.toString(), json.writeValueAsString(paymentEvent))
                .get(10, TimeUnit.SECONDS);
        Thread.sleep(600);
        verify(eventInventory, times(1)).commit(eq(eventId), any(), anyString(), anyString(), any());
        assertThat(outboxEvents.findAll()).hasSize(1);
    }

    @Test
    void temporaryEventOutageRetriesViaKafkaRetryTopicAndEventuallyConfirms() throws Exception {
        UUID eventId = UUID.randomUUID();
        UUID tierId = UUID.randomUUID();
        BookingResponse created = createDistributedBooking(eventId, tierId);
        UUID paymentId = UUID.randomUUID();
        UUID correlationId = UUID.randomUUID();

        doThrow(new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "temporary"))
                .doThrow(new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "temporary"))
                .doNothing()
                .when(eventInventory).commit(eq(eventId), any(), anyString(), anyString(), any());

        var paymentEvent = DomainEvent.create(
                "PaymentSucceeded",
                paymentId,
                correlationId,
                Map.of("paymentId", paymentId.toString(), "bookingId", created.id().toString())
        );
        kafka.send(KafkaTopics.PAYMENT, paymentId.toString(), json.writeValueAsString(paymentEvent))
                .get(10, TimeUnit.SECONDS);

        Awaitility.await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> {
            assertThat(bookings.findById(created.id()).orElseThrow().getStatus())
                    .isEqualTo(BookingStatus.CONFIRMED);
            assertThat(processedPaymentEvents.existsById(paymentEvent.eventId())).isTrue();
            verify(eventInventory, times(3)).commit(eq(eventId), any(), anyString(), anyString(), any());
        });
    }

    @Test
    void permanentErrorsGoDirectlyToDlq() throws Exception {
        String badKey = UUID.randomUUID().toString();
        String badBody = "{broken-json";
        kafka.send(KafkaTopics.PAYMENT, badKey, badBody).get(10, TimeUnit.SECONDS);

        UUID unknownPaymentId = UUID.randomUUID();
        UUID unknownBookingId = UUID.randomUUID();
        var unknownBookingEvent = DomainEvent.create(
                "PaymentSucceeded",
                unknownPaymentId,
                UUID.randomUUID(),
                Map.of("paymentId", unknownPaymentId.toString(), "bookingId", unknownBookingId.toString())
        );
        kafka.send(KafkaTopics.PAYMENT, unknownPaymentId.toString(), json.writeValueAsString(unknownBookingEvent))
                .get(10, TimeUnit.SECONDS);

        String dlq = KafkaTopics.PAYMENT + ".booking.dlq";
        List<ConsumerRecord<String, String>> badRecords = pollTopicForKey(dlq, badKey, 1);
        assertThat(badRecords).hasSize(1);
        assertThat(badRecords.getFirst().value()).isEqualTo(badBody);

        List<ConsumerRecord<String, String>> unknownRecords = pollTopicForKey(dlq, unknownPaymentId.toString(), 1);
        assertThat(unknownRecords).hasSize(1);
    }

    private List<ConsumerRecord<String, String>> pollTopicForKey(String topic, String key, int expectedCount) {
        List<ConsumerRecord<String, String>> matched = new ArrayList<>();
        try (var consumer = new KafkaConsumer<String, String>(
                KafkaTestUtils.consumerProps("it-observer-" + UUID.randomUUID(), "true", broker),
                new StringDeserializer(), new StringDeserializer())) {
            consumer.assign(List.of(
                    new TopicPartition(topic, 0),
                    new TopicPartition(topic, 1),
                    new TopicPartition(topic, 2)));
            consumer.seekToBeginning(consumer.assignment());
            long deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos();
            while (System.nanoTime() < deadline && matched.size() < expectedCount) {
                for (var record : consumer.poll(Duration.ofMillis(300))) {
                    if (key.equals(record.key())) {
                        matched.add(record);
                    }
                }
            }
        }
        return matched;
    }
}
