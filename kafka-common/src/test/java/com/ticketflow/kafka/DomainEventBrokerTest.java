package com.ticketflow.kafka;

import com.ticketflow.kafka.consumer.DomainEventReader;
import com.ticketflow.kafka.model.DomainEvent;
import com.ticketflow.kafka.producer.DomainEventPublisher;
import com.ticketflow.kafka.validation.DomainEventValidator;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.test.EmbeddedKafkaKraftBroker;
import org.springframework.kafka.test.utils.KafkaTestUtils;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.*;

class DomainEventBrokerTest {
    @Test void publishesAndReadsOnIsolatedKraftBroker() throws Exception {
        String topic = "tf018.contract." + UUID.randomUUID();
        var broker = new EmbeddedKafkaKraftBroker(1, 1, topic);
        broker.afterPropertiesSet();
        try {
            var producerProps = KafkaTestUtils.producerProps(broker);
            producerProps.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
            producerProps.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
            var factory = new DefaultKafkaProducerFactory<String, String>(producerProps);
            try (var consumer = new KafkaConsumer<String, String>(
                    KafkaTestUtils.consumerProps("tf018-" + UUID.randomUUID(), "true", broker),
                    new StringDeserializer(), new StringDeserializer())) {
                consumer.assign(java.util.List.of(new TopicPartition(topic, 0)));
                consumer.seekToBeginning(consumer.assignment());
                UUID aggregate = UUID.randomUUID();
                var event = DomainEvent.create("PaymentSucceeded", aggregate, UUID.randomUUID(),
                        Map.of("paymentId", aggregate.toString(), "bookingId", UUID.randomUUID().toString()));
                var validator = new DomainEventValidator();
                var publisher = new DomainEventPublisher(new KafkaTemplate<>(factory), JsonMapper.builder().build(), validator);
                publisher.publish(topic, event).get(10, TimeUnit.SECONDS);
                var record = KafkaTestUtils.getSingleRecord(consumer, topic, Duration.ofSeconds(10));
                assertEquals(aggregate.toString(), record.key());
                assertEquals(event.eventId(), new DomainEventReader(JsonMapper.builder().build(), validator)
                        .read(record.value()).eventId());
            } finally {
                factory.destroy();
            }
        } finally {
            broker.destroy();
        }
    }
}
