# TicketFlow — runbook de démonstration backend

Ce runbook couvre le catalogue, Booking, paiement simulé, billet, notification, rapports TF-026, MCP TF-028, l’assistant IA/Telegram et Kafka avec les fixtures synthétiques de `contracts/fixtures`.

## Prérequis

Docker Desktop démarré, JDK 21, Maven Wrapper, Node/npm pour Angular, PowerShell et Git Bash/WSL pour les scripts Bash. Copier `.env.example` vers `.env` et renseigner les valeurs locales privées ; ne jamais versionner `.env`.

## Démarrage

```powershell
docker compose --env-file .env -f infra/docker-compose.yml up -d --wait
docker compose --env-file .env -f infra/docker-compose.yml ps
.\mvnw -pl services/conf-server spring-boot:run
.\mvnw -pl services/Discovery-server spring-boot:run
```

Pour la démonstration isolée TF-032, utiliser exclusivement `infra/docker-compose.tf032-demo.yml`. Elle utilise le projet `ticketflow-tf032-demo`, MySQL `127.0.0.1:13307`, Kafka `127.0.0.1:19092`, Keycloak `127.0.0.1:18180` et les volumes `tf032_demo_*`. La stack principale sur 3307/9092/8180 n'est pas ciblée par les scripts TF-032.

Les vérifications de syntaxe Git Bash du 29 décembre 2026 sont PASS : `bash -n scripts/demo/seed.sh` et `bash -n scripts/demo/reset.sh`.

Premier seed corrigé : PASS, exit code 0. Deuxième seed : PASS, exit code 0. Les snapshots sont identiques : idempotence PASS. Le mode `demo.one-shot=true` utilise un contexte servlet avec `--server.port=0`; chaque loader termine sa transaction puis ferme proprement le contexte via `SpringApplication.exit`. Config/Eureka et les traitements automatiques sont désactivés pour cette exécution. Les trois loaders se terminent proprement après validation des transactions.

La transaction est exécutée via `TransactionTemplate` dans chaque loader : le callback de chargement retourne avant l'appel à `SpringApplication.exit`, donc le commit précède la fermeture du contexte. Une fixture absente ou invalide provoque une exception et un code Maven non nul ; elle ne peut pas produire un faux succès.

Démarrer ensuite, dans des terminaux séparés : customer-service, event-service, booking-service, payment-service, ticket-service, notification-service, mcp-server, ai-assistant-service, puis gateway-server. Utiliser le profil `demo` pour customer, event et booking. Les ports d’infrastructure sont MySQL `3307`, Kafka `9092`, Keycloak `8180`, Config `8888`, Eureka `8761`, Gateway `8080`, MCP `8088`, assistant `8089`, frontend `4200`.

## Fixtures et démonstration

Depuis Git Bash/WSL : `bash scripts/demo/seed.sh`. Variables nécessaires : `SERVER_ADDRESS=127.0.0.1`, `TICKETFLOW_DEMO_PROFILE=demo`, `COMPOSE_PROJECT_NAME=ticketflow-tf032-demo`, `TICKETFLOW_ENV_FILE=.env.demo-isolated`, `TICKETFLOW_BOOKING_INVENTORY_JOB_ENABLED=false`, `TICKETFLOW_BOOKING_OUTBOX_ENABLED=false` et `TICKETFLOW_BOOKING_PAYMENT_CONSUMER_ENABLED=false`. Le script attend la readiness Compose, transmet les destinations isolées aux JVM et utilise `demo.one-shot=true`. Les fixtures chargent 3 clients, 3 événements, 2 catégories tarifaires et 4 réservations. Standard vaut 150 MAD pour 400 places ; VIP vaut 400 MAD pour 100 places.

Associer un utilisateur local CLIENT dans Keycloak, ouvrir le catalogue Angular, réserver l’événement publié, déclencher le paiement simulé, puis vérifier billet et notification. Un organisateur peut ouvrir les rapports TF-026. Pour MCP, appeler uniquement les outils de `GET /mcp-server/api/v1/mcp/tools`; l’assistant applique la même allowlist. Telegram nécessite son secret webhook local.

## Vérifications

```powershell
docker compose --env-file .env -f infra/docker-compose.yml ps
.\infra\scripts\check-local.sh
.\mvnw -pl services/booking-service -Dit.test=BookingFeignSmokeIT,FeignResilienceIT verify
.\mvnw -pl services/mcp-server -Dtest=McpReleaseSmokeTest,McpServerIntegrationTest test
.\mvnw test
```

La présence de topics ne prouve pas le fonctionnement des consommateurs. Consulter séparément les groupes :

Sous Git Bash Windows, utiliser `MSYS_NO_PATHCONV=1` et la stack isolée :

```bash
MSYS_NO_PATHCONV=1 docker compose -p ticketflow-tf032-demo -f infra/docker-compose.tf032-demo.yml exec kafka /opt/kafka/bin/kafka-topics.sh --bootstrap-server kafka:29092 --list
MSYS_NO_PATHCONV=1 docker compose -p ticketflow-tf032-demo -f infra/docker-compose.tf032-demo.yml exec kafka /opt/kafka/bin/kafka-consumer-groups.sh --bootstrap-server kafka:29092 --list
MSYS_NO_PATHCONV=1 docker compose -p ticketflow-tf032-demo -f infra/docker-compose.tf032-demo.yml exec kafka /opt/kafka/bin/kafka-consumer-groups.sh --bootstrap-server kafka:29092 --describe --all-groups
```

```powershell
docker exec infra-kafka-1 /opt/kafka/bin/kafka-consumer-groups.sh --bootstrap-server localhost:29092 --list
docker exec infra-kafka-1 /opt/kafka/bin/kafka-consumer-groups.sh --bootstrap-server localhost:29092 --describe --group booking-service
docker exec infra-kafka-1 /opt/kafka/bin/kafka-consumer-groups.sh --bootstrap-server localhost:29092 --describe --group payment-service
docker exec infra-kafka-1 /opt/kafka/bin/kafka-consumer-groups.sh --bootstrap-server localhost:29092 --describe --group notification-service
docker exec infra-kafka-1 /opt/kafka/bin/kafka-consumer-groups.sh --bootstrap-server localhost:29092 --describe --group ticket-service
```

Un groupe absent ou sans partition assignée reste `NOT RUN`/`BLOCKED`, même si ses topics existent.

Le healthcheck Kafka et l'accès au broker sont PASS, mais aucune sortie de topic ni de groupe n'a été observée dans le conteneur isolé le 29 décembre 2026. La santé réelle des consommateurs reste donc `NOT RUN`.

`McpReleaseSmokeTest` vérifie allowlist, schémas et refus d'outil inconnu ; `McpServerIntegrationTest` vérifie HTTP, disponibilité, JWT/rôles/scopes, délégation, erreurs downstream, timeout, circuit breaker, audit et actuator. `BookingFeignSmokeIT` (4/4 tests) couvre le smoke de release Booking → Customer/Event (readiness `/actuator/health`, succès `201`, erreur contrôlée `404`, indisponibilité `503`) sans refaire la saga ; `FeignResilienceIT` (5/5 tests) complète avec les scénarios circuit breaker et reprise.

## Reset et arrêt

Prévisualiser : `TICKETFLOW_DRY_RUN=true bash scripts/demo/reset.sh`. Pour supprimer uniquement les lignes marquées fixtures : `TICKETFLOW_DEMO_CONFIRM=RESET-DEMO bash scripts/demo/reset.sh`. Le reset sans confirmation est refusé (exit code 2), le dry-run retourne 0 sans changer le snapshot, et le reset confirmé restaure les mêmes quantités, IDs, tarifs et capacités (RESET SNAPSHOT PASS). Le script refuse tout profil/projet/port non isolé et ne fait ni `down -v`, ni suppression globale, ni DROP DATABASE.

## Test isolé des scripts

Ne pas exécuter ces commandes sur une stack qui contient des données à conserver. Utiliser un projet Compose séparé et des volumes nommés dédiés, sans réutiliser les volumes TicketFlow existants :

```bash
export TICKETFLOW_DEMO_PROFILE=demo
export TICKETFLOW_ENV_FILE="$PWD/.env.demo-isolated"
export COMPOSE_PROJECT_NAME=ticketflow-tf032-demo
export SERVER_ADDRESS=127.0.0.1
export TICKETFLOW_BOOKING_INVENTORY_JOB_ENABLED=false
export TICKETFLOW_BOOKING_OUTBOX_ENABLED=false
export TICKETFLOW_BOOKING_PAYMENT_CONSUMER_ENABLED=false
cp .env.example "$TICKETFLOW_ENV_FILE"
docker compose --env-file "$TICKETFLOW_ENV_FILE" -f infra/docker-compose.tf032-demo.yml up -d --wait mysql kafka keycloak
bash -n scripts/demo/seed.sh scripts/demo/reset.sh
bash scripts/demo/seed.sh
bash scripts/demo/seed.sh
TICKETFLOW_DRY_RUN=true bash scripts/demo/reset.sh
TICKETFLOW_DEMO_CONFIRM=RESET-DEMO bash scripts/demo/reset.sh
```

Le second seed conserve les mêmes IDs et n'augmente pas le nombre de fixtures. Après reset, les quatre bookings `fixture-booking-*`, les trois comptes `demo-fixture-*`, les événements `organizer_subject=demo-organizer`, tarifs et capacités reviennent à l'état des JSON : RESET SNAPSHOT PASS. Cette procédure a été exécutée le 29 décembre 2026 dans la stack isolée ; aucun reset n'a ciblé la stack principale. Pour Windows, les scripts utilisent Git Bash et `./mvnw`.

Les loaders reçoivent des URLs JDBC distinctes : `customer_service`, `event_service` et `booking_service`, tous sur le port isolé 13307. L’utilisateur MySQL `ticketflow` et son mot de passe sont transmis sans affichage. Kafka est forcé sur 19092 et le token Keycloak local sur 18180. Toute destination héritée ou lue dans `TICKETFLOW_ENV_FILE` qui cible un autre port est refusée avant le chargement ou le reset.

## Limites

TF-022 doit être confirmé officiellement. Les appels Telegram/LLM ne sont pas validés sans credentials locaux. Config Server est facultatif et n'a pas été démarré pendant les tests ciblés du 29 décembre 2026. Avertissements non bloquants : Flyway, Mockito et LoadBalancer. La préservation des données non-demo n'a pas été démontrée par un test réel dédié ; la validation depuis un environnement totalement vierge reste à confirmer. Ayman Yassine reste le validateur final.
