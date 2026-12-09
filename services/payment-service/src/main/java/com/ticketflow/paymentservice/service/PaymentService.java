package com.ticketflow.paymentservice.service;

import com.ticketflow.paymentservice.client.BookingPaymentFeignClient;
import com.ticketflow.paymentservice.client.PayableBookingView;
import com.ticketflow.paymentservice.dto.PaymentRequest;
import com.ticketflow.paymentservice.dto.PaymentResponse;
import com.ticketflow.paymentservice.entities.PaymentAttempt;
import com.ticketflow.paymentservice.events.PaymentFailedEvent;
import com.ticketflow.paymentservice.events.PaymentSucceededEvent;
import com.ticketflow.paymentservice.exceptions.BusinessRuleException;
import com.ticketflow.paymentservice.exceptions.ResourceNotFoundException;
import com.ticketflow.paymentservice.provider.PaymentProvider;
import com.ticketflow.paymentservice.provider.PaymentResult;
import com.ticketflow.paymentservice.repos.PaymentRepo;
import feign.FeignException;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.UUID;

@Service
@Transactional
public class PaymentService {

    private static final String TOPIC = "payment.events.v1";

    private final PaymentRepo payments;
    private final BookingPaymentFeignClient bookingClient;
    private final PaymentProvider provider;
    private final KafkaTemplate<String, Object> kafka;

    public PaymentService(PaymentRepo payments, BookingPaymentFeignClient bookingClient,
                          PaymentProvider provider, KafkaTemplate<String, Object> kafka) {
        this.payments = payments;
        this.bookingClient = bookingClient;
        this.provider = provider;
        this.kafka = kafka;
    }

    public PaymentResponse initiate(PaymentRequest request, Long callerId) {
        // Idempotence
        payments.findByIdempotencyKeyAndBookingId(request.idempotencyKey(), request.bookingId())
                .ifPresent(existing -> { throw new IdempotentPaymentException(existing); });

        // Read payable from Booking
        PayableBookingView booking;
        try {
            booking = bookingClient.getPayable(request.bookingId());
        } catch (FeignException.NotFound ex) {
            throw new ResourceNotFoundException("Payable booking", request.bookingId());
        }

        if (booking.expiresAt() != null && booking.expiresAt().isBefore(Instant.now()))
            throw new BusinessRuleException("Booking has expired");

        PaymentAttempt attempt = new PaymentAttempt(
                booking.id(), booking.customerId(), booking.eventId(),
                request.idempotencyKey(), booking.totalPrice());
        payments.saveAndFlush(attempt);

        PaymentResult result = provider.process(request.idempotencyKey(), booking.totalPrice());

        if (result.success()) {
            attempt.succeed();
            kafka.send(TOPIC, attempt.getId().toString(),
                    PaymentSucceededEvent.of(attempt.getId(), booking.id(),
                            booking.customerId(), booking.eventId(), booking.totalPrice()));
        } else {
            attempt.fail(result.failureReason());
            kafka.send(TOPIC, attempt.getId().toString(),
                    PaymentFailedEvent.of(attempt.getId(), booking.id(),
                            booking.customerId(), booking.eventId(),
                            booking.totalPrice(), result.failureReason()));
        }

        return PaymentResponse.from(payments.saveAndFlush(attempt));
    }

    @Transactional(readOnly = true)
    public PaymentResponse get(UUID id) {
        return payments.findById(id)
                .map(PaymentResponse::from)
                .orElseThrow(() -> new ResourceNotFoundException("PaymentAttempt", id));
    }

    public static class IdempotentPaymentException extends RuntimeException {
        public final PaymentAttempt existing;
        IdempotentPaymentException(PaymentAttempt existing) {
            super("idempotent");
            this.existing = existing;
        }
    }
}
