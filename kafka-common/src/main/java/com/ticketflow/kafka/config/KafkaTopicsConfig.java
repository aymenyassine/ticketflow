package com.ticketflow.kafka.config;

import com.ticketflow.kafka.constants.KafkaTopics;
import java.util.ArrayList;
import java.util.List;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaAdmin;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "ticketflow.kafka.topics.create", havingValue = "true")
public class KafkaTopicsConfig {
    @Bean KafkaAdmin.NewTopics ticketFlowTopics(@Value("${ticketflow.kafka.topics.partitions:3}") int partitions,
            @Value("${ticketflow.kafka.topics.replicas:1}") int replicas,
            @Value("${ticketflow.kafka.topics.notification:false}") boolean notification) {
        List<NewTopic> topics = new ArrayList<>();
        for (String name : new String[]{KafkaTopics.EVENT, KafkaTopics.BOOKING, KafkaTopics.PAYMENT,
                KafkaTopics.TICKET, KafkaTopics.PAYMENT_OUTBOX_DLQ}) {
            topics.add(TopicBuilder.name(name).partitions(partitions).replicas(replicas).build());
        }
        if (notification) topics.add(TopicBuilder.name(KafkaTopics.NOTIFICATION_REQUESTS)
                .partitions(partitions).replicas(replicas).build());
        return new KafkaAdmin.NewTopics(topics.toArray(NewTopic[]::new));
    }
}
