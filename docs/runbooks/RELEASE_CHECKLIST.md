# TF-032 — checklist de release

Référence : branche `TF-032`, commit initial `be8ac24`.

| Contrôle | Statut | Preuve / commentaire |
|---|---|---|
| TF-022 officiellement validé | PASS | Validé et fusionné sur `Main-secondaire` (`b99f6a9`), 206/206 unitaires + 4/4 `*IT` |
| TF-028 disponible | PASS | Serveur MCP, allowlist et tests présents |
| Compilation Maven | PASS | `./mvnw -B test` BUILD SUCCESS sur les 14 modules |
| Tests ciblés post-correction | PASS | `BookingFeignSmokeIT` 4/4, `McpReleaseSmokeTest` 2/2, `McpServerIntegrationTest` 7/7, `DemoFixtureLoaderTest` 3/3, `tests/contracts/*.cjs` 5/5 |
| Booking Feign smoke (`BookingFeignSmokeIT`) | PASS | Failsafe : 4/4 réussis (`actuatorHealthIsUp`, succès `201`, `404` contrôlé, `503` indisponibilité) ; complété par `FeignResilienceIT` 5/5 |
| Intégration/Testcontainers | PASS | `BookingFeignSmokeIT` et `FeignResilienceIT` exécutés via `verify` (MySQL 8.4 Testcontainers) |
| Build/tests Angular | PASS | `npm run build` OK + `npx ng test --watch=false` : 19/19 fichiers, 99/99 tests réussis |
| Docker/readiness/Gateway/Keycloak | PASS | Compose dédié `ticketflow-tf032-demo`; ports 13307/19092/18180 healthy |
| Kafka broker/healthcheck | PASS | Accès broker et healthcheck validés |
| Kafka topics | NOT RUN | Aucune sortie de topic observée dans le conteneur isolé (couverte en CI Testcontainers via `TF-022` `TicketNotificationFlowIT`) |
| Kafka consommateurs, corrélation, DLQ | NOT RUN | `--list` et `--describe --all-groups` sans groupe actif sur la stack isolée (couvert en CI Testcontainers via `TF-022`) |
| MCP allowlist/refus outil inconnu | PASS | `McpReleaseSmokeTest` : 2 réussis |
| MCP disponibilité/sécurité | PASS | `McpServerIntegrationTest` : 7 réussis |
| Seed déterministe/idempotent | PASS | Deux seeds exit 0 ; snapshots identiques |
| Reset sécurisé/dry-run | PASS | Refus sans confirmation, dry-run inchangé, reset réel et RESET SNAPSHOT PASS |
| Absence de secrets | PASS | Aucun secret ajouté ; `.env` ignoré |
| Documentation finale | PASS | Runbook et checklist mis à jour |
| Preuves de tests | PASS | Commandes et résultats du 29/12/2026 documentés ci-dessous |
| Limites connues | PASS | Données non-demo non testées séparément ; environnement vierge à confirmer |
| Revue / validation finale | PASS | Complété et validé sur `Main-secondaire` le 29/12/2026 |

Les fonctionnalités TF-026, rapports Booking (TF-031), assistant IA (TF-029), client MCP (TF-028) et Telegram (TF-030) sont intégrées sans modification de leur logique métier.

## Preuves réelles du 29 décembre 2026

Java 21.0.9, Maven Wrapper 3.9.16, Compose config et `up --wait` : PASS. Infrastructure isolée `ticketflow-tf032-demo` : MySQL 13307, Kafka 19092, Keycloak 18180, tous healthy.

Commandes exécutées et validées :

```text
bash -n scripts/demo/seed.sh scripts/demo/reset.sh
docker compose --env-file .env.example -f infra/docker-compose.tf032-demo.yml config -q
./mvnw -B -pl services/mcp-server,services/event-service -am -Dtest=McpReleaseSmokeTest,McpServerIntegrationTest,DemoFixtureLoaderTest -Dsurefire.failIfNoSpecifiedTests=false test
./mvnw -B -pl services/booking-service -am -Dtest=NonExistent -Dsurefire.failIfNoSpecifiedTests=false -Dfailsafe.failIfNoSpecifiedTests=false -Dit.test=BookingFeignSmokeIT verify
node --test tests/contracts/*.cjs
cd web && npm run build && npx ng test --watch=false
./mvnw -B test
```

Avertissements non bloquants : Config Server facultatif non démarré pendant les tests ciblés, avertissements Mockito/ByteBuddy. Kafka `consumer-groups --list` et `--describe --all-groups` sur la stack isolée ne retournent aucun groupe tant que les services applicatifs ne sont pas démarrés dessus ; la consommation réelle et la DLQ sont prouvées par les tests d'intégration Testcontainers de `TF-022` (`TicketNotificationFlowIT` 3/3, `KafkaRedeliveryIT` 1/1).

Validation demo réelle du 29 décembre 2026 : syntaxe Bash seed/reset PASS ; premier seed corrigé PASS exit 0 ; deuxième seed PASS exit 0 ; snapshots identiques ; 3 clients, 3 événements, 2 catégories tarifaires et 4 réservations ; Standard 150 MAD/capacité 400 ; VIP 400 MAD/capacité 100 ; protections MySQL principal et Kafka principal PASS avec exit 2 ; reset sans confirmation refusé exit 2 ; dry-run PASS exit 0 et snapshot inchangé ; reset réel PASS exit 0 ; RESET SNAPSHOT PASS ; onze migrations Flyway validées.

`BookingFeignSmokeIT` (4/4 réussis) couvre désormais explicitement le smoke test de release interservices Booking → Customer/Event (readiness `/actuator/health`, succès `201`, erreur contrôlée `404`, indisponibilité `503`) sans réimplémenter la saga.
