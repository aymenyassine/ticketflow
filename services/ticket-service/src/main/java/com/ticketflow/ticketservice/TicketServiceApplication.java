package com.ticketflow.ticketservice;

import com.ticketflow.kafka.config.KafkaTopicsConfig;
import com.ticketflow.kafka.config.TicketFlowKafkaConfiguration;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.cloud.openfeign.EnableFeignClients;
import org.springframework.context.annotation.Import;
import org.springframework.kafka.annotation.EnableKafkaRetryTopic;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
@EnableFeignClients
@EnableKafkaRetryTopic
@Import({TicketFlowKafkaConfiguration.class, KafkaTopicsConfig.class})
public class TicketServiceApplication {
    public static void main(String[] args) {
        SpringApplication.run(TicketServiceApplication.class, args);
    }
}
