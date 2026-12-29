# TF-032 — checklist de release

Référence : branche `TF-032`, commit initial `be8ac24`.

| Contrôle | Statut | Preuve / commentaire |
|---|---|---|
| TF-022 officiellement validé | BLOCKED | Confirmation officielle requise |
| TF-028 disponible | PASS | Serveur MCP, allowlist et tests présents |
| Compilation Maven | PASS | Maven Wrapper 3.9.16 ; security-common/kafka-common BUILD SUCCESS |
| Tests ciblés post-correction | PASS | 65/65 selon rapports Surefire/Failsafe, zéro échec/erreur/ignoré |
| Booking Feign smoke (`FeignResilienceIT`) | PASS | Failsafe : 5 tests réussis |
| Intégration/Testcontainers | PASS | FeignResilienceIT exécuté via verify |
| Build/tests Angular | NOT RUN | Dépend de Node/npm |
| Docker/readiness/Gateway/Keycloak | PASS | Compose dédié `ticketflow-tf032-demo`; ports 13307/19092/18180 healthy |
| Kafka broker/healthcheck | PASS | Accès broker et healthcheck validés |
| Kafka topics | NOT RUN | Aucune sortie de topic observée dans le conteneur isolé |
| Kafka consommateurs, corrélation, DLQ | NOT RUN | `--list` et `--describe --all-groups` sans aucun groupe |
| MCP allowlist/refus outil inconnu | PASS | McpReleaseSmokeTest : 2 réussis |
| MCP disponibilité/sécurité | PASS | McpServerIntegrationTest : 7 réussis |
| Seed déterministe/idempotent | PASS | Deux seeds exit 0 ; snapshots identiques |
| Reset sécurisé/dry-run | PASS | Refus sans confirmation, dry-run inchangé, reset réel et RESET SNAPSHOT PASS |
| Absence de secrets | PASS | Aucun secret ajouté ; `.env` ignoré |
| Documentation finale | PASS | Runbook ajouté |
| Preuves de tests | PASS | Commandes et résultats du 29/12/2026 documentés ci-dessous |
| Limites connues | PASS | Données non-demo non testées séparément ; environnement vierge à confirmer |
| Revue Adam | NOT RUN | Requise |
| Validation Ayman Yassine | NOT RUN | Requise |

Les fonctionnalités TF-026, rapports Booking, assistant IA, client MCP et Telegram sont prises en compte sans modification de leur logique métier.

## Preuves réelles du 29 décembre 2026

Java 21.0.9, Maven Wrapper 3.9.16, Compose config et `up --wait` : PASS. Infrastructure isolée `ticketflow-tf032-demo` : MySQL 13307, Kafka 19092, Keycloak 18180, tous healthy. Rapports les plus récents : Customer Service 14 tests, Event Service 30 tests, FeignResilienceIT 5 tests, McpReleaseSmokeTest 2 tests, McpServerIntegrationTest 7 tests, kafka-common 7 tests. Total : 65/65, zéro échec, erreur ou test ignoré.

Commandes exécutées :

```text
docker compose --env-file .env -f infra/docker-compose.yml up -d --wait
.\mvnw.cmd -pl "security-common,kafka-common" -am install -DskipTests
.\mvnw.cmd -pl services/mcp-server "-Dtest=McpReleaseSmokeTest" test
.\mvnw.cmd -pl services/mcp-server "-Dtest=McpServerIntegrationTest" test
.\mvnw.cmd -pl services/booking-service "-Dit.test=FeignResilienceIT" verify
.\mvnw.cmd -pl kafka-common verify
docker exec infra-kafka-1 /opt/kafka/bin/kafka-topics.sh --bootstrap-server localhost:29092 --list
```

Avertissements non bloquants : Config Server facultatif non démarré pendant les tests ciblés, avertissements Mockito, fermeture de connexions MySQL et arrêt forcé de la JVM après FeignResilienceIT malgré `BUILD SUCCESS`. Kafka `consumer-groups --list` et `--describe --all-groups` ne retournent aucun groupe ; la consommation réelle reste NOT RUN.

Validation demo réelle du 29 décembre 2026 : syntaxe Bash seed/reset PASS ; premier seed corrigé PASS exit 0 ; deuxième seed PASS exit 0 ; snapshots identiques ; 3 clients, 3 événements, 2 catégories tarifaires et 4 réservations ; Standard 150 MAD/capacité 400 ; VIP 400 MAD/capacité 100 ; protections MySQL principal et Kafka principal PASS avec exit 2 ; reset sans confirmation refusé exit 2 ; dry-run PASS exit 0 et snapshot inchangé ; reset réel PASS exit 0 ; RESET SNAPSHOT PASS ; onze migrations Flyway validées.

Le premier seed avait échoué avec `HttpSecurity` en mode non web ; cette preuve historique est conservée. Le seed corrigé utilise `demo.one-shot=true`, contexte servlet, port dynamique et fermeture Spring propre après commit.

Le mode one-shot utilise `TransactionTemplate` pour garantir le commit avant `SpringApplication.exit`. Les erreurs de fixture interrompent le loader et produisent un code non nul. Résultat post-correction : PASS.

La réutilisation de `FeignResilienceIT` est justifiée : ses cinq scénarios couvrent déjà le contrat Feign Customer/Event, succès, 503 contrôlé, timeout, 404 non compté, ouverture/fail-fast/reprise du circuit breaker. Restent non couverts : un smoke nommé `BookingFeignSmokeIT` et une vérification live Eureka/readiness. Aucun doublon n'est ajouté.
