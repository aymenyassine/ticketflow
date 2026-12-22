package com.ticketflow.paymentservice;

import static org.assertj.core.api.Assertions.assertThat;

import com.ticketflow.paymentservice.repos.PaymentOutboxRepo;
import com.ticketflow.paymentservice.repos.PaymentRepo;
import com.ticketflow.paymentservice.repos.RefundRepo;
import com.ticketflow.paymentservice.repos.WebhookDeliveryRepo;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

@SpringBootTest
@ActiveProfiles("test")
class PaymentServiceApplicationTests {

    @Autowired
    PaymentRepo paymentRepo;

    @Autowired
    RefundRepo refundRepo;

    @Autowired
    WebhookDeliveryRepo webhookDeliveryRepo;

    @Autowired
    PaymentOutboxRepo paymentOutboxRepo;

    @MockitoBean
    KafkaTemplate<String, String> kafkaTemplate;

    @Test
    void contextLoadsWithFlywayAndJpaSchemaValidation() {
        assertThat(paymentRepo).isNotNull();
        assertThat(refundRepo).isNotNull();
        assertThat(webhookDeliveryRepo).isNotNull();
        assertThat(paymentOutboxRepo).isNotNull();
    }
}
