package com.ticketflow.eventservice.demo;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ticketflow.eventservice.repos.EventRepo;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.boot.SpringApplication;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import java.io.UncheckedIOException;

import java.io.IOException;
import java.time.Instant;
import java.sql.Timestamp;
import java.util.UUID;

/**
 * TF-011 — Chargeur de fixtures de démonstration (event-service).
 *
 * <p>Actif uniquement avec le profil Spring {@code demo}.
 * Insère les événements définis dans
 * {@code src/main/resources/fixtures/demo-events.json} sans créer
 * de doublons : si un enregistrement avec le même ID stable existe déjà,
 * il est ignoré (idempotence).
 *
 * <h2>Démarrer en mode démo</h2>
 * <pre>
 *   mvn spring-boot:run -pl services/event-service \
 *       -Dspring-boot.run.profiles=demo
 * </pre>
 *
 * <h2>Réinitialiser la démo (vider et recharger)</h2>
 * <pre>
 *   mvn spring-boot:run -pl services/event-service \
 *       -Dspring-boot.run.profiles=demo \
 *       "-Dspring-boot.run.arguments=--demo.reset=true"
 * </pre>
 *
 * <h2>Règles</h2>
 * <ul>
 *   <li>Aucune vraie donnée personnelle dans les fixtures.</li>
 *   <li>IDs stables : {@code 00000000-0000-4000-8000-00000000XXXX}.</li>
 *   <li>Idempotent : exécutable plusieurs fois sans doublons.</li>
 *   <li>N'affecte jamais le profil {@code default} ou {@code production}.</li>
 * </ul>
 */
@Component
@Profile("demo")
@Order(1)
public class DemoFixtureLoader implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(DemoFixtureLoader.class);

    /** Chemin dans le classpath principal (src/main/resources). */
    private static final String FIXTURE_PATH = "fixtures/events.json";

    /** Sujet organisateur synthétique — identifie les lignes de démo pour la suppression. */
    private static final String DEMO_SUBJECT = "demo-organizer";

    private final EventRepo eventRepo;
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final ConfigurableApplicationContext context;
    private final boolean oneShot;
    private final TransactionTemplate transaction;

    public DemoFixtureLoader(EventRepo eventRepo, JdbcTemplate jdbc, ObjectMapper mapper,
            ConfigurableApplicationContext context, @Value("${demo.one-shot:false}") boolean oneShot,
            org.springframework.transaction.PlatformTransactionManager transactionManager) {
        this.eventRepo = eventRepo;
        this.jdbc      = jdbc;
        this.mapper    = mapper;
        this.context   = context;
        this.oneShot   = oneShot;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    @Override
    public void run(ApplicationArguments args) throws IOException {
        try {
            transaction.executeWithoutResult(status -> {
                try { load(args); } catch (IOException e) { throw new UncheckedIOException(e); }
            });
        } catch (UncheckedIOException e) { throw e.getCause(); }
        if (oneShot) SpringApplication.exit(context, () -> 0);
    }

    void load(ApplicationArguments args) throws IOException {
        boolean reset = args.containsOption("demo.reset");

        if (reset) {
            log.info("[DEMO] Réinitialisation demandée — suppression des données de démonstration...");
            cleanDemo();
            log.info("[DEMO] Tables de démonstration vidées.");
        }

        ClassPathResource resource = new ClassPathResource(FIXTURE_PATH);
        if (!resource.exists()) {
            if (oneShot) throw new IllegalStateException("Missing demo fixture: " + FIXTURE_PATH);
            log.warn("[DEMO] Fichier de fixtures introuvable : {} — chargement ignoré.", FIXTURE_PATH);
            return;
        }

        log.info("[DEMO] Chargement des fixtures event-service depuis {}...", FIXTURE_PATH);
        JsonNode root = mapper.readTree(resource.getInputStream());

        if (!root.isArray()) {
            if (oneShot) throw new IllegalStateException("Demo fixture must be a JSON array: " + FIXTURE_PATH);
            log.warn("[DEMO] Le fichier de fixtures n'est pas un tableau JSON — ignoré.");
            return;
        }

        int created = 0;
        int skipped = 0;

        for (JsonNode node : root) {
            UUID id = UUID.fromString(node.get("id").asText());

            if (eventRepo.existsById(id)) {
                if (isDemoEvent(id)) {
                    loadTiers(id, node);
                }
                log.debug("[DEMO] Événement {} déjà présent — ignoré (idempotent).", id);
                skipped++;
                continue;
            }

            insertEvent(id, node);
            loadTiers(id, node);
            created++;
        }

        log.info("[DEMO] Fixtures chargées : {} créés, {} ignorés (déjà présents).", created, skipped);
    }

    /** Loads only tiers belonging to a demo event; stable fixture IDs make this idempotent. */
    private void loadTiers(UUID eventId, JsonNode event) {
        JsonNode tiers = event.path("tiers");
        if (!tiers.isArray()) return;
        for (JsonNode tier : tiers) {
            UUID tierId = UUID.fromString(tier.path("id").asText());
            Integer present = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM ticket_tier WHERE id = UUID_TO_BIN(?)", Integer.class, tierId.toString());
            if (present != null && present > 0) continue;
            jdbc.update("""
                    INSERT INTO ticket_tier
                      (id, event_id, name, price, capacity, max_per_order,
                       sales_start, sales_end, active)
                    VALUES (UUID_TO_BIN(?), UUID_TO_BIN(?), ?, ?, ?, ?, ?, ?, true)
                    """, tierId.toString(), eventId.toString(), tier.path("name").asText(),
                    tier.path("price").decimalValue(), tier.path("capacity").asInt(),
                    tier.path("maxPerOrder").asInt(), timestamp(tier.path("salesStart").asText()),
                    timestamp(tier.path("salesEnd").asText()));
        }
    }

    private boolean isDemoEvent(UUID eventId) {
        String subject = jdbc.queryForObject(
                "SELECT organizer_subject FROM simple_events WHERE id = UUID_TO_BIN(?)",
                String.class, eventId.toString());
        return DEMO_SUBJECT.equals(subject);
    }

    private static Timestamp timestamp(String value) {
        return Timestamp.from(Instant.parse(value));
    }

    // -------------------------------------------------------------------------
    // Insertion JDBC directe
    // -------------------------------------------------------------------------

    /**
     * Insère un événement directement en base via JDBC.
     *
     * <p>On contourne volontairement le workflow {@code Event.edit()} / {@code publish()}
     * qui exige un {@code EventRequest} complet et des contraintes métier (venue, tiers...).
     * Les fixtures de démo représentent un état cible déjà stabilisé, pas un flux producteur.
     * Cette approche est strictement limitée au profil {@code demo}.
     */
    private void insertEvent(UUID id, JsonNode node) {
        String status      = node.path("status").asText("DRAFT");
        String title       = node.path("title").asText("Événement démo");
        String description = node.path("description").asText("Fixture TF-011");
        String venue       = node.path("venue").asText("Salle démo");
        Instant startsAt   = Instant.parse(node.path("startsAt").asText());
        double price       = node.path("price").asDouble(0.0);
        int capacity       = node.path("capacity").asInt(100);
        Instant now        = Instant.now();

        jdbc.update("""
                INSERT INTO simple_events
                  (id, title, description, venue, starts_at, price, capacity,
                   status, created_at, organizer_subject, version,
                   catalogue_enabled)
                VALUES (UUID_TO_BIN(?), ?, ?, ?, ?, ?, ?, ?, ?, ?, 0, false)
                """,
                id.toString(), title, description, venue,
                java.sql.Timestamp.from(startsAt),
                price, capacity, status,
                java.sql.Timestamp.from(now),
                DEMO_SUBJECT
        );

        log.info("[DEMO] Événement inséré : id={} title='{}' status={}", id, title, status);
    }

    // -------------------------------------------------------------------------
    // Nettoyage
    // -------------------------------------------------------------------------

    /**
     * Supprime toutes les lignes de démonstration identifiées par
     * {@code organizer_subject = 'demo-organizer'}.
     * N'affecte jamais les données de production.
     */
    private void cleanDemo() {
        // Supprimer les outbox liés aux événements de démo
        int outboxDeleted = jdbc.update("""
                DELETE FROM outbox_event
                WHERE aggregate_id IN (
                    SELECT id FROM simple_events WHERE organizer_subject = ?
                )
                """, DEMO_SUBJECT);

        // Supprimer les tiers liés
        int tiersDeleted = jdbc.update("""
                DELETE FROM ticket_tier
                WHERE event_id IN (
                    SELECT id FROM simple_events WHERE organizer_subject = ?
                )
                """, DEMO_SUBJECT);

        // Supprimer les événements de démo
        int eventsDeleted = jdbc.update(
                "DELETE FROM simple_events WHERE organizer_subject = ?",
                DEMO_SUBJECT
        );

        log.info("[DEMO] Suppression : {} événements, {} tiers, {} outbox supprimés.",
                eventsDeleted, tiersDeleted, outboxDeleted);
    }
}
