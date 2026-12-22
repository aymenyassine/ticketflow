package com.ticketflow.eventservice;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.context.annotation.Import;
import com.ticketflow.kafka.config.TicketFlowKafkaConfiguration;
import com.ticketflow.kafka.config.KafkaTopicsConfig;

@SpringBootApplication
@EnableScheduling
@Import({TicketFlowKafkaConfiguration.class, KafkaTopicsConfig.class})
public class EventServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(EventServiceApplication.class, args);
    }

}
