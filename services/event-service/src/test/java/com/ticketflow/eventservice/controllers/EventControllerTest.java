package com.ticketflow.eventservice.controllers;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class EventControllerTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;

    private String publishSinglePriceEvent(String title, String venue) throws Exception {
        var organizer = jwt().jwt(j -> j.subject("organizer-" + UUID.randomUUID()))
                .authorities(new SimpleGrantedAuthority("ROLE_ORGANISATEUR"));
        String body = json.writeValueAsString(Map.of("title", title, "description", "Live show",
                "venue", venue, "startsAt", Instant.now().plus(10, ChronoUnit.DAYS).toString(),
                "price", 100, "capacity", 10));
        String created = mvc.perform(post("/api/v1/admin/events").with(organizer)
                .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.status").value("DRAFT"))
                .andReturn().getResponse().getContentAsString();
        String id = json.readTree(created).get("id").asText();
        mvc.perform(post("/api/v1/admin/events/" + id + "/publish").with(organizer))
                .andExpect(status().isOk());
        return id;
    }

    @Test void draftAndClosedEventsStayInvisibleToThePublicCatalogue() throws Exception {
        var organizer = jwt().jwt(j -> j.subject("organizer-1"))
                .authorities(new SimpleGrantedAuthority("ROLE_ORGANISATEUR"));
        String title = "Concert " + UUID.randomUUID();
        String body = json.writeValueAsString(Map.of("title", title, "description", "Live show",
                "venue", "Rabat", "startsAt", Instant.now().plus(10, ChronoUnit.DAYS).toString(),
                "price", 100, "capacity", 10));
        String created = mvc.perform(post("/api/v1/admin/events").with(organizer)
                .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String id = json.readTree(created).get("id").asText();

        // Draft detail: 404, indistinguishable from an unknown event
        mvc.perform(get("/api/v1/events/" + id)).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/events/" + UUID.randomUUID())).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/events").param("q", title))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(0))
                .andExpect(jsonPath("$.content.length()").value(0));

        mvc.perform(post("/api/v1/admin/events/" + id + "/publish").with(organizer))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("PUBLISHED"));
        mvc.perform(get("/api/v1/events/" + id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.price").value(100))
                .andExpect(jsonPath("$.capacity").value(10))
                .andExpect(jsonPath("$.catalogVersion").exists())
                .andExpect(jsonPath("$.organizerSubject").doesNotExist())
                .andExpect(jsonPath("$.version").doesNotExist());
        byte[] catalogue = mvc.perform(get("/api/v1/events").param("q", title))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].id").value(id))
                .andExpect(jsonPath("$.content[0].availability").value("AVAILABLE"))
                .andExpect(jsonPath("$.content[0].startingPrice").value(100))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andReturn().getResponse().getContentAsByteArray();
        Files.write(Path.of("target/event-contract-response.json"), catalogue);

        mvc.perform(post("/api/v1/admin/events/" + id + "/close").with(organizer))
                .andExpect(status().isOk());
        mvc.perform(get("/api/v1/events/" + id)).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/events").param("q", title))
                .andExpect(jsonPath("$.totalElements").value(0));
    }

    @Test void unknownParameterSortAndBoundsAreRejected() throws Exception {
        publishSinglePriceEvent("Reject me", "Casablanca");
        mvc.perform(get("/api/v1/events").param("foo", "bar"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/events").param("sort", "organizerId,asc"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/events").param("size", "1000"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/events").param("page", "abc"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/events").param("from", "2026-01-02T00:00:00Z").param("to", "2026-01-01T00:00:00Z"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/events").param("minPrice", "200").param("maxPrice", "100"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/events").param("category", "not-a-uuid"))
                .andExpect(status().isBadRequest());
        // valid bounds still work
        mvc.perform(get("/api/v1/events").param("size", "50").param("page", "0")
                .param("sort", "price,asc").param("minPrice", "0").param("maxPrice", "500"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.size").value(50))
                .andExpect(jsonPath("$.sort").value("price,asc"));
    }
}
