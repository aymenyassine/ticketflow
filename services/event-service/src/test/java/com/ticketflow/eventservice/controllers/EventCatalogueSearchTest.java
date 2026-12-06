package com.ticketflow.eventservice.controllers;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * TF-007 acceptance tests: combined filters, pagination with a stable order,
 * draft exclusion and the public mapping of published catalogue events.
 * Every test uses its own cities, categories and price bands so that the
 * shared H2 database never leaks data from another test class.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class EventCatalogueSearchTest {
    private static final String ADMIN = "/api/v1/admin/events";
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate db;

    private JsonNode postJson(ObjectNode body, String path, RequestPostProcessor organizer) throws Exception {
        return json.readTree(mvc.perform(post(path).with(organizer).contentType(MediaType.APPLICATION_JSON)
                .content(body.toString())).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString());
    }

    private String createVenue(String city) throws Exception {
        return postJson(json.createObjectNode().put("name", "Salle " + city + "-" + UUID.randomUUID())
                .put("city", city), ADMIN + "/venues", organizer()).get("id").asText();
    }

    private String createCategory(String name) throws Exception {
        return postJson(json.createObjectNode().put("name", name),
                ADMIN + "/categories", organizer()).get("id").asText();
    }

    private RequestPostProcessor organizer() {
        return jwt().jwt(j -> j.subject("search-owner-" + UUID.randomUUID()))
                .authorities(new SimpleGrantedAuthority("ROLE_ORGANISATEUR"));
    }

    /** Publishes a catalogue event with two tiers and returns its id. */
    private String publishCatalogueEvent(String title, String city, UUID categoryId,
            Instant start, double tierPrice) throws Exception {
        start = start.truncatedTo(ChronoUnit.SECONDS);
        RequestPostProcessor organizer = organizer();
        String venueId = createVenue(city);
        ObjectNode draft = json.createObjectNode().put("title", title)
                .put("description", "Description de " + title)
                .put("venueId", venueId)
                .put("categoryId", categoryId.toString())
                .put("capacity", 100)
                .put("startsAt", start.toString())
                .put("endsAt", start.plusSeconds(7200).toString());
        var tiers = draft.putArray("tiers");
        tiers.addObject().put("name", "Standard").put("price", tierPrice).put("capacity", 80)
                .put("maxPerOrder", 4)
                .put("salesStart", start.minus(1, ChronoUnit.DAYS).toString())
                .put("salesEnd", start.toString());
        tiers.addObject().put("name", "VIP").put("price", tierPrice * 3).put("capacity", 20)
                .put("maxPerOrder", 2)
                .put("salesStart", start.minus(1, ChronoUnit.DAYS).toString())
                .put("salesEnd", start.toString());
        JsonNode created = postJson(draft, ADMIN, organizer);
        String id = created.get("id").asText();
        mvc.perform(post(ADMIN + "/" + id + "/publish").with(organizer)).andExpect(status().isOk());
        return id;
    }

    @Test void combinedFiltersCityCategoryPeriodAndPrice() throws Exception {
        String cityA = "VilleA-" + UUID.randomUUID();
        String cityB = "VilleB-" + UUID.randomUUID();
        String concertName = "Concert " + UUID.randomUUID();
        String theatreName = "Theatre " + UUID.randomUUID();
        UUID concert = UUID.fromString(createCategory(concertName));
        UUID theatre = UUID.fromString(createCategory(theatreName));
        Instant base = Instant.now().plus(300, ChronoUnit.DAYS).truncatedTo(ChronoUnit.SECONDS);
        // distinctive prices so no other test's 100/200 MAD events interfere
        String concertA = publishCatalogueEvent("Nuit du Rock " + UUID.randomUUID(), cityA, concert, base, 333);
        String theatreA = publishCatalogueEvent("Piece Classique " + UUID.randomUUID(), cityA, theatre,
                base.plus(1, ChronoUnit.DAYS), 555);
        publishCatalogueEvent("Festival Elsewhere " + UUID.randomUUID(), cityB, concert, base, 777);
        // a draft that must never surface
        ObjectNode draft = json.createObjectNode().put("title", "Brouillon Invisible " + UUID.randomUUID())
                .put("description", "invisible").put("venue", "Anywhere")
                .put("startsAt", base.plus(2, ChronoUnit.DAYS).toString())
                .put("price", 150).put("capacity", 10);
        postJson(draft, ADMIN, organizer());

        // city only (case-insensitive)
        mvc.perform(get("/api/v1/events").param("city", cityA.toLowerCase()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(2));
        // city + category
        mvc.perform(get("/api/v1/events").param("city", cityA).param("category", concert.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].id").value(concertA))
                .andExpect(jsonPath("$.content[0].categoryId").value(concert.toString()))
                .andExpect(jsonPath("$.content[0].categoryName").value(concertName))
                .andExpect(jsonPath("$.content[0].startingPrice").value(333))
                .andExpect(jsonPath("$.content[0].city").value(cityA))
                .andExpect(jsonPath("$.content[0].availability").value("AVAILABLE"));
        // price range: only starting prices in [300,400] -> the 333 one
        mvc.perform(get("/api/v1/events").param("minPrice", "300").param("maxPrice", "400"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].id").value(concertA));
        // period: events starting strictly after base
        mvc.perform(get("/api/v1/events").param("from", base.plusSeconds(1).toString())
                .param("city", cityA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].id").value(theatreA));
        // text search on the description, case-insensitive
        mvc.perform(get("/api/v1/events").param("q", "nuit du rock"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].id").value(concertA));
        // combined filters
        mvc.perform(get("/api/v1/events").param("city", cityA).param("q", "rock")
                .param("minPrice", "1").param("maxPrice", "5000").param("size", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1));
    }

    @Test void paginationKeepsAStableDeterministicOrder() throws Exception {
        String city = "OrdreCity-" + UUID.randomUUID();
        UUID ordre = UUID.fromString(createCategory("Ordre " + UUID.randomUUID()));
        Instant start = Instant.now().plus(400, ChronoUnit.DAYS).truncatedTo(ChronoUnit.SECONDS);
        List<String> ids = new ArrayList<>();
        for (int i = 0; i < 3; i++)
            ids.add(publishCatalogueEvent("Ordre " + i + " " + UUID.randomUUID(), city, ordre,
                    start.plusSeconds(3600L * (i + 1)), 111 + i));
        // two events sharing the same start date in the same filtered city
        String sameStart1 = publishCatalogueEvent("Egalite 1 " + UUID.randomUUID(), city, ordre, start, 111);
        String sameStart2 = publishCatalogueEvent("Egalite 2 " + UUID.randomUUID(), city, ordre, start, 111);
        ids.add(sameStart1);
        ids.add(sameStart2);

        List<String> pageOne = contentIds(city, 0, 3);
        List<String> pageTwo = contentIds(city, 1, 3);
        List<String> all = new ArrayList<>(pageOne);
        all.addAll(pageTwo);
        List<String> published = new ArrayList<>(ids);
        for (String id : all) assertTrue(published.remove(id), id + " appeared but was not expected/already seen");
        assertTrue(published.isEmpty(), "missing events: " + published);
        // both equal-start events are the earliest: they share the first page
        assertTrue(pageOne.contains(sameStart1) && pageOne.contains(sameStart2),
                "equal startAt events should share the first page, got " + pageOne);
    }

    private List<String> contentIds(String city, int page, int size) throws Exception {
        String body = mvc.perform(get("/api/v1/events").param("page", String.valueOf(page))
                .param("size", String.valueOf(size)).param("city", city))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        List<String> ids = new ArrayList<>();
        for (JsonNode item : json.readTree(body).get("content")) ids.add(item.get("id").asText());
        return ids;
    }

    @Test void detailExposesTiersWithoutInternalData() throws Exception {
        UUID show = UUID.fromString(createCategory("Show " + UUID.randomUUID()));
        String id = publishCatalogueEvent("One Woman Show " + UUID.randomUUID(),
                "ShowCity-" + UUID.randomUUID(), show, Instant.now().plus(500, ChronoUnit.DAYS), 150);
        String body = mvc.perform(get("/api/v1/events/" + id)).andExpect(status().isOk())
                .andExpect(jsonPath("$.organizerSubject").doesNotExist())
                .andExpect(jsonPath("$.version").doesNotExist())
                .andExpect(jsonPath("$.catalogVersion").exists())
                .andReturn().getResponse().getContentAsString();
        JsonNode detail = json.readTree(body);
        assertEquals(2, detail.get("tiers").size());
        for (JsonNode tier : detail.get("tiers")) {
            assertFalse(tier.has("capacity"), "tier capacity must not be exposed publicly");
            assertTrue(tier.has("availability"));
        }
        assertTrue(detail.get("tiers").get(0).get("price").asDouble() <=
                detail.get("tiers").get(1).get("price").asDouble());
    }
}
