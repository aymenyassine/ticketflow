package com.ticketflow.eventservice.demo;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ticketflow.eventservice.repos.EventRepo;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.util.UUID;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class DemoFixtureLoaderTest {
    @Mock EventRepo eventRepo;
    @Mock JdbcTemplate jdbc;
    @Mock ConfigurableApplicationContext context;
    @Mock PlatformTransactionManager transactionManager;

    @org.junit.jupiter.api.BeforeEach
    void transactionStub() {
        when(transactionManager.getTransaction(any(TransactionDefinition.class)))
                .thenReturn(new SimpleTransactionStatus());
    }

    @Test
    void loadsStableTierIdsForNewDemoEvents() throws Exception {
        when(eventRepo.existsById(any(UUID.class))).thenReturn(false);
        when(jdbc.queryForObject(anyString(), eq(Integer.class), any())).thenReturn(0);

        new DemoFixtureLoader(eventRepo, jdbc, new ObjectMapper(), context, false, transactionManager)
                .run(new DefaultApplicationArguments());

        verify(jdbc, times(2)).update(contains("INSERT INTO ticket_tier"), any(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void fillsMissingTiersWhenDemoEventAlreadyExists() throws Exception {
        when(eventRepo.existsById(any(UUID.class))).thenReturn(true);
        when(jdbc.queryForObject(contains("organizer_subject"), eq(String.class), any()))
                .thenReturn("demo-organizer");
        when(jdbc.queryForObject(contains("ticket_tier"), eq(Integer.class), any())).thenReturn(0);

        new DemoFixtureLoader(eventRepo, jdbc, new ObjectMapper(), context, false, transactionManager)
                .run(new DefaultApplicationArguments());

        verify(jdbc, times(2)).update(contains("INSERT INTO ticket_tier"), any(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void doesNotEnrichAnExistingNonDemoEvent() throws Exception {
        when(eventRepo.existsById(any(UUID.class))).thenReturn(true);
        when(jdbc.queryForObject(contains("organizer_subject"), eq(String.class), any()))
                .thenReturn("real-organizer");

        new DemoFixtureLoader(eventRepo, jdbc, new ObjectMapper(), context, false, transactionManager)
                .run(new DefaultApplicationArguments());

        verify(jdbc, never()).update(contains("INSERT INTO ticket_tier"), any(), any(), any(), any(), any(), any(), any(), any());
    }
}
