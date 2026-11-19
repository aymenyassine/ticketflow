package com.ticketflow.eventservice.controllers;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class CatalogueAdminTest {
    private static final String ADMIN = "/api/v1/admin/events";
    private final RequestPostProcessor organizer = jwt().jwt(j -> j.subject("catalogue-owner"))
            .authorities(new SimpleGrantedAuthority("ROLE_ORGANISATEUR"));
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate db;

    private JsonNode create(String path, ObjectNode body) throws Exception {
        String result = mvc.perform(post(path).with(organizer).contentType(MediaType.APPLICATION_JSON)
                .content(body.toString())).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return json.readTree(result);
    }

    private ObjectNode catalogue() throws Exception {
        String venue = create(ADMIN + "/venues", json.createObjectNode().put("name", "Salle A").put("city", "Rabat"))
                .get("id").asText();
        String category = create(ADMIN + "/categories", json.createObjectNode().put("name", "Musique"))
                .get("id").asText();
        Instant start = Instant.now().plus(10, ChronoUnit.DAYS).truncatedTo(ChronoUnit.SECONDS);
        ObjectNode draft = json.createObjectNode().put("title", "Concert").put("description", "Concert de test")
                .put("venueId", venue).put("categoryId", category).put("capacity", 100)
                .put("startsAt", start.toString()).put("endsAt", start.plusSeconds(7200).toString());
        var tiers = draft.putArray("tiers");
        var standard = tiers.addObject().put("name", "Standard").put("price", 100).put("capacity", 80)
                .put("maxPerOrder", 4).put("salesStart", start.minusSeconds(86400).toString())
                .put("salesEnd", start.toString());
        tiers.add(standard.deepCopy().put("name", "VIP").put("price", 200).put("capacity", 20));
        return draft;
    }

    @Test void publishAndCloseKeepPublicContractAuditAndOutboxConsistent() throws Exception {
        ObjectNode draft = catalogue();
        JsonNode created = create(ADMIN, draft);
        String id = created.get("id").asText();
        String path = ADMIN + "/" + id;
        assertEquals(2, created.get("tiers").size());
        String correlation = UUID.randomUUID().toString();
        mvc.perform(post(path + "/publish").with(organizer).header("X-Correlation-ID", correlation))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("PUBLISHED"));
        mvc.perform(get("/api/v1/events/" + id)).andExpect(status().isOk())
                .andExpect(jsonPath("$.category").value("Musique")).andExpect(jsonPath("$.price").value(100))
                .andExpect(jsonPath("$.city").value("Rabat")).andExpect(jsonPath("$.version").doesNotExist())
                .andExpect(jsonPath("$.organizerSubject").doesNotExist());
        String overlapping = create(ADMIN, draft).get("id").asText();
        mvc.perform(post(ADMIN + "/" + overlapping + "/publish").with(organizer)).andExpect(status().isConflict());
        mvc.perform(post(path + "/publish").with(organizer)).andExpect(status().isConflict());
        mvc.perform(post(path + "/close").with(organizer)).andExpect(status().isOk());
        mvc.perform(get("/api/v1/events/" + id)).andExpect(status().isNotFound());
        UUID eventId = UUID.fromString(id);
        assertEquals(3, db.queryForObject("select count(*) from event_audit where event_id=?", Integer.class, eventId));
        assertEquals(2, db.queryForObject("select count(*) from outbox_event where aggregate_id=?", Integer.class, eventId));
        assertEquals("{\"eventId\":\"" + id + "\"}", db.queryForObject(
                "select payload from outbox_event where aggregate_id=? and correlation_id=? and event_type='EventPublished'",
                String.class, eventId, UUID.fromString(correlation)));
    }

    @Test void incompleteDraftUnknownReferencesAndInvalidSalesWindows() throws Exception {
        ObjectNode draft = catalogue();
        ObjectNode empty = draft.deepCopy();
        empty.remove(java.util.List.of("venueId", "categoryId", "endsAt", "tiers"));
        String id = create(ADMIN, empty).get("id").asText();
        mvc.perform(post(ADMIN + "/" + id + "/publish").with(organizer)).andExpect(status().isConflict());
        mvc.perform(post(ADMIN + "/venues").with(jwt().authorities(new SimpleGrantedAuthority("ROLE_CLIENT")))
                .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"Salle\",\"city\":\"Rabat\"}"))
                .andExpect(status().isForbidden());
        ObjectNode missing = draft.deepCopy().put("venueId", UUID.randomUUID().toString());
        mvc.perform(post(ADMIN).with(organizer).contentType(MediaType.APPLICATION_JSON).content(missing.toString()))
                .andExpect(status().isNotFound());
        ObjectNode tier = (ObjectNode) draft.get("tiers").get(0);
        tier.put("salesStart", tier.get("salesEnd").asText());
        mvc.perform(post(ADMIN).with(organizer).contentType(MediaType.APPLICATION_JSON).content(draft.toString()))
                .andExpect(status().isConflict());
    }

    @Test void draftCanBeCompletedWithoutOverwritingTierHistoryOrStaleVersions() throws Exception {
        ObjectNode draft = catalogue();
        JsonNode complete = draft.deepCopy();
        draft.remove("categoryId");
        JsonNode created = create(ADMIN, draft);
        String path = ADMIN + "/" + created.get("id").asText();
        mvc.perform(post(path + "/publish").with(organizer)).andExpect(status().isConflict());
        draft.put("categoryId", complete.get("categoryId").asText()).put("capacity", 90);
        ((ObjectNode) draft.get("tiers").get(0)).put("price", 90);
        draft.put("version", created.get("version").asLong());
        mvc.perform(put(path).with(organizer).contentType(MediaType.APPLICATION_JSON).content(draft.toString()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.price").value(90)).andExpect(jsonPath("$.version").value(1));
        mvc.perform(put(path).with(organizer).contentType(MediaType.APPLICATION_JSON).content(draft.toString()))
                .andExpect(status().isConflict());
        mvc.perform(post(path + "/publish").with(organizer)).andExpect(status().isConflict());
        assertEquals(1, db.queryForObject("select count(*) from ticket_tier where event_id=? and not active",
                Integer.class, UUID.fromString(created.get("id").asText())));
        draft.put("endsAt", Instant.now().toString()).put("version", 1);
        mvc.perform(put(path).with(organizer).contentType(MediaType.APPLICATION_JSON).content(draft.toString()))
                .andExpect(status().isConflict());
    }
}
