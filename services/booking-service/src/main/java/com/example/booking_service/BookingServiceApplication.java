package com.example.booking_service;
import com.ticketflow.kafka.config.TicketFlowKafkaConfiguration;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.cloud.openfeign.EnableFeignClients;
import org.springframework.context.annotation.Import;
import org.springframework.kafka.annotation.EnableKafkaRetryTopic;
import org.springframework.scheduling.annotation.EnableScheduling;
@SpringBootApplication
@EnableFeignClients
@EnableScheduling
@Import(TicketFlowKafkaConfiguration.class)
@EnableKafkaRetryTopic
public class BookingServiceApplication {
    public static void main(String[] args) { SpringApplication.run(BookingServiceApplication.class, args); }
}
