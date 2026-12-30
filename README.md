# TicketFlow

**A hands-on reference project for learning Spring Cloud and microservices, built around a real-world ticket booking platform.**

TicketFlow is an open-source educational project that takes you from
"what is a microservice?" to building resilient, event-driven, observable
distributed systems with the Spring ecosystem.

Instead of yet another e-commerce demo, it tackles problems that naturally
require distributed-systems patterns: limited seat inventory, concurrent
bookings, unreliable payment providers, and asynchronous notifications.

## Équipe

<p>
  <a href="https://github.com/aymenyassine"><img src="https://github.com/aymenyassine.png?size=100" width="64" height="64" alt="aymenyassine" title="aymenyassine"></a>
  <a href="https://github.com/FADWA673"><img src="https://github.com/FADWA673.png?size=100" width="64" height="64" alt="FADWA673" title="FADWA673"></a>
  <a href="https://github.com/islych"><img src="https://github.com/islych.png?size=100" width="64" height="64" alt="islych" title="islych"></a>
  <a href="https://github.com/adam-zaghi"><img src="https://github.com/adam-zaghi.png?size=100" width="64" height="64" alt="adam-zaghi" title="adam-zaghi"></a>
  <a href="https://github.com/IsmailBoubarad"><img src="https://github.com/IsmailBoubarad.png?size=100" width="64" height="64" alt="IsmailBoubarad" title="IsmailBoubarad"></a>
  <a href="https://github.com/BasmaAlami-ing"><img src="https://github.com/BasmaAlami-ing.png?size=100" width="64" height="64" alt="BasmaAlami-ing" title="BasmaAlami-ing"></a>
</p>

## What you will learn

- **Service discovery & routing**: Eureka and Spring Cloud Gateway
- **Centralized configuration**: Spring Cloud Config with dynamic refresh
- **Inter-service communication**: declarative REST clients with OpenFeign
- **Resilience**: circuit breaker, retry, timeout, bulkhead and fallbacks (Resilience4J)
- **Event-driven architecture**: asynchronous messaging with Apache Kafka
- **Distributed transactions**: Saga pattern, Outbox pattern, idempotency
- **Containerization**: Docker and Docker Compose
- **AI integration** *(later)*: natural-language search and RAG assistant with Spring AI

## Architecture

| Module | Role | Key technology | Status |
|---|---|---|---|
| `customer-service` | Customer profiles (CRUD) | Spring Web, JPA | Done |
| `gateway-server` (`api-gateway` in Eureka) | Single entry point and routing | Spring Cloud Gateway | Done |
| `discovery-server` | Service registry | Eureka | Done |
| `event-service` | Events and seats catalog | Spring Web, JPA | Done |
| `conf-server` (`config-server` application) | Centralized configuration | Spring Cloud Config | Done |
| `booking-service` | Booking and seat locking | OpenFeign, Resilience4J | Planned |
| `payment-service` | Simulated payment provider (random failures) | Resilience4J | Planned |
| `notification-service` | Confirmation emails/SMS | Kafka consumer | Planned |
| `ai-assistant-service` | Natural-language search, recommendations | Spring AI | Later |

## UML & Conception

L'architecture repose sur une base de données par microservice, des appels synchrones **OpenFeign** protégés par **Resilience4j** (timeouts, circuit breakers) pour les validations immédiates, et **Apache Kafka** (avec Outbox transactionnel et déduplication) pour les événements de domaine.

### Architecture globale & flux inter-services

```mermaid
flowchart LR
    Web["Angular Web (4200)"] -->|OIDC PKCE + REST| GW["API Gateway (8080)"]
    TG["Telegram / AI Assistant"] -->|MCP Streamable HTTP| MCP["MCP Tool Server"]
    KC["Keycloak (8180)"] -.->|JWT / OIDC| GW

    GW --> CS["customer-service"]
    GW --> ES["event-service"]
    GW --> BS["booking-service"]
    GW --> PS["payment-service"]
    GW --> TS["ticket-service"]

    BS -->|OpenFeign: eligibility| CS
    BS -->|OpenFeign: catalogue & hold/commit/release| ES
    BS -->|OpenFeign: ticket-usage| TS
    PS -->|OpenFeign: payable booking| BS
    TS -->|OpenFeign: confirmed booking| BS
    NS["notification-service"] -->|OpenFeign: recipient prefs| CS
    MCP -->|OpenFeign| ES
    MCP -->|OpenFeign| BS

    ES -->|EventPublished / EventClosed| K[(Kafka)]
    PS -->|PaymentSucceeded / PaymentFailed| K
    BS -->|BookingConfirmed / Cancelled / Expired| K
    TS -->|TicketIssued| K
    K --> BS
    K --> TS
    K --> NS

    EUREKA["Discovery Server (8761)"] -.->|Registry| GW
    CFG["Config Server (8888)"] -.->|CONFIG_GIT_URI| BS
```

### Séquence métier : Réservation, Paiement, Billet et Notification

```mermaid
sequenceDiagram
    actor C as Client (JWT)
    participant GW as API Gateway
    participant B as booking-service
    participant Cust as customer-service
    participant Ev as event-service
    participant Pay as payment-service
    participant K as Kafka
    participant T as ticket-service
    participant N as notification-service

    C->>GW: POST /booking-service/api/v1/bookings (Idempotency-Key)
    GW->>B: Forward JWT
    B->>Cust: GET /internal/v1/customers/me/eligibility (OpenFeign)
    Cust-->>B: CustomerEligibilityView
    B->>Ev: POST /internal/v1/inventory/holds (OpenFeign atomique)
    Ev-->>B: InventoryHoldView (prix figé)
    B-->>C: 201 Created (PENDING_PAYMENT)

    C->>GW: POST /payment-service/api/v1/payments
    GW->>Pay: Forward JWT
    Pay->>B: GET /internal/v1/bookings/{id}/payable
    Pay->>K: PaymentSucceeded (Outbox)
    K-->>B: Consume PaymentSucceeded
    B->>Ev: POST /internal/v1/inventory/holds/{id}/commit
    B->>K: BookingConfirmed (Outbox)
    K-->>T: Consume BookingConfirmed
    T->>B: GET /internal/v1/bookings/{id}/confirmed
    T->>K: TicketIssued
    K-->>N: Consume BookingConfirmed / TicketIssued
    N->>Cust: GET /internal/v1/customers/{id}/recipient
```

## Répartition des tâches par membre

Suivi de l'équipe (29 tickets, 137 SP — état synchronisé au 21 décembre 2026) :

| Membre | Tickets (Responsable) | Appui sur | Statut au 21 déc. 2026 |
|---|---|---|---|
| **Ayman Yassine** | `TF-002` *(repris)*, `TF-010`, `TF-015`, `TF-019`, `TF-027`, `TF-028` | `TF-012`, `TF-017` + validation finale | `TF-002`, `TF-010`, `TF-015` ✅ · `TF-019`, `TF-027`, `TF-028` à faire |
| **Adam** | `TF-006`, `TF-009`, `TF-018` *(et `TF-002` initial)* | `TF-003`, `TF-008`, `TF-014`, `TF-015`, `TF-025`, `TF-027`, `TF-032` | `TF-006`, `TF-009` ✅ · `TF-018` ⏳ partiel |
| **Islam** | `TF-003`, `TF-007`, `TF-011`, `TF-013`, `TF-030` | `TF-006`, `TF-009`, `TF-018`, `TF-021`, `TF-023`, `TF-026`, `TF-029` | `TF-003`, `TF-007`, `TF-011` ✅ · `TF-013` ⏳ partiel · `TF-030` à faire |
| **Basma** | `TF-008`, `TF-012`, `TF-014`, `TF-020`, `TF-021` | `TF-011`, `TF-013`, `TF-016`, `TF-024` | `TF-008`, `TF-012` ✅ · `TF-014`, `TF-020`, `TF-021` à faire |
| **Ismail** | `TF-016`, `TF-017`, `TF-029`, `TF-031` | `TF-002`, `TF-019`, `TF-020`, `TF-028`, `TF-030` | `TF-017` ✅ · `TF-016`, `TF-029`, `TF-031` à faire |
| **Fadwa** | `TF-023`, `TF-024`, `TF-025`, `TF-026`, `TF-032` | `TF-007`, `TF-031` | `TF-023` à `TF-026`, `TF-032` à faire *(branches `TF-023`/`TF-025` créées)* |
| **Toute l'équipe** | `TF-022` *(Démo backend complète — 5 SP)* | — | À faire après `TF-017` à `TF-021` |

## Roadmap

Each step has a Git tag and a lesson in `docs/lessons/`.

| Tag | Content |
|---|---|
| `step-00-setup` | Parent POM, repo structure, CI |
| `step-01-customer-service` | First business service |
| `step-02-gateway-static` | Gateway with static routes |
| `step-03-discovery` | Eureka + load-balanced routing |
| `step-04-event-service` | Second business service |
| `step-05-config` | Config Server |
| `step-06-booking-feign` | booking-service + OpenFeign |
| `step-07-resilience` | payment-service + Resilience4J |
| `step-08-kafka` | Events + notification-service |
| `step-09-saga` | Saga, Outbox, idempotency |
| `step-10-security` | Keycloak (customer-service integration) |
| `step-11-observability` | Tracing and metrics |
| `step-12-ai` | Spring AI |

To follow a lesson, check out its tag: `git checkout step-01-customer-service`.

## Tech stack

Java 21 · Spring Boot 4 · Spring Cloud 2025.1 · Resilience4J · Apache Kafka ·
MySQL · Docker / Docker Compose · Spring AI (later)

## Repository structure

    ticketflow/
    ├── docs/            # lessons, ADRs, templates
    ├── infra/           # docker-compose and infrastructure config
    ├── config-repo/     # configuration served by the config server
    └── services/        # one folder per microservice, each with its own README

Every module is independently runnable and testable, and documents itself in
its own `README.md`.

## Getting started

Prerequisites: JDK 21, Maven (or the included wrapper), Docker.

    git clone https://github.com/<your-user>/ticketflow.git
    cd ticketflow
    ./mvnw clean verify
    ./mvnw -pl security-common -am install -DskipTests

## Run the local infrastructure

From the repository root, copy the example once, then set a private
`KC_BOOTSTRAP_ADMIN_PASSWORD` in the Git-ignored `.env` before the first startup.

    cp -n .env.example .env
    docker compose --env-file .env -f infra/docker-compose.yml up -d --wait
    docker compose -f infra/docker-compose.yml ps

Start the Spring applications locally once all three services are healthy.
MySQL uses `localhost:3307` and initializes the customer, booking and event
schemas. Spring clients use `localhost:9092` for Kafka. Containers on the
Compose network use `kafka:29092`. The Kafka check queries the broker for
its topics. Keycloak runs in development mode on `http://localhost:8180`.
Its check waits for the imported TicketFlow realm to serve OIDC metadata.

    # Verify OIDC discovery and send/read one Kafka message (Bash, curl, Python 3).
    ./infra/scripts/check-local.sh
    docker compose -f infra/docker-compose.yml down

The realm seeds a public `ticketflow-web` client for `http://localhost:4200`
(authorization code with PKCE) and local roles CLIENT, ORGANISATEUR, SUPPORT,
and ADMIN. To inspect Kafka visually, start the optional UI at
`http://localhost:8090` and include its profile when stopping:

    docker compose -f infra/docker-compose.yml --profile tools up -d --wait
    docker compose -f infra/docker-compose.yml --profile tools down

Named volumes preserve service data between runs. Keycloak imports the realm
and creates the bootstrap administrator on initial setup. To start MySQL alone,
use `docker compose -f infra/docker-compose.yml up -d mysql`.

## TF-009 — Customer profiles and preferences

Customer Service manages the business profile associated with a Keycloak
identity. Authentication credentials remain in Keycloak; Customer Service
stores profile data, preferences and account status.

Creating a Keycloak user does not automatically create a Customer profile.
An authenticated user with the CLIENT role creates their profile through
POST /api/v1/customers/me. The backend links the profile to the JWT subject
(`sub`); the client does not supply a Keycloak user ID.

### Personal API

The following paths are accessed through the gateway:

| Method | Gateway path | Purpose |
|---|---|---|
| POST | `/customer-service/api/v1/customers/me` | Create the authenticated user's profile |
| GET | `/customer-service/api/v1/customers/me` | Read their profile |
| PATCH / PUT | `/customer-service/api/v1/customers/me` | Update their profile |
| GET | `/customer-service/api/v1/customers/me/preferences` | Read notification and language preferences |
| PATCH / PUT | `/customer-service/api/v1/customers/me/preferences` | Update preferences |
| DELETE | `/customer-service/api/v1/customers/me` | Request account closure |

Supported preference fields:

```json
{
  "locale": "fr",
  "transactionalEmails": true,
  "informationalEmails": false,
  "channels": {"EMAIL": true, "TELEGRAM": false, "IN_APP": true}
}
```

## TF-010 access rules

Use the browser client `ticketflow-web` with OIDC authorization code and PKCE
(S256). The local issuer is `http://localhost:8180/realms/ticketflow`.
Set `TICKETFLOW_ISSUER` when using a different issuer. The gateway and APIs
expect an access token for the `ticketflow-api` audience. Assign development
users their appropriate realm roles in Keycloak.

| Gateway path | Access |
|---|---|
| GET `/event-service/api/v1/events` and event details | Public published catalogue |
| `/event-service/api/v1/admin/events` and its operations | ORGANISATEUR for their own events, ADMIN for all events |
| POST / GET / PUT `/customer-service/api/v1/customers/me` | CLIENT creates, reads or updates their own profile |
| Other customer management operations | ADMIN |
| `/booking-service/api/v1/bookings` and its operations | CLIENT for reservations owned by their linked customer ID |

To link an existing profile, an ADMIN verifies ownership and calls
`PUT /customer-service/api/v1/customers/{id}/identity/{keycloakUserId}`
with the user UUID from Keycloak. Repeating the same link is safe. Existing
events with no organizer remain accessible for administration by ADMIN.

Booking delegates the caller’s bearer token only to the internal Customer
identity lookup, which requires CLIENT and the `customer:self` scope and
returns the caller’s numeric customer ID. The public catalogue call carries
no bearer. The gateway excludes internal paths. CORS uses
`ticketflow.web-origin` (default `http://localhost:4200`). Each gateway
instance limits each route to `ticketflow.requests-per-route-per-minute`
(default 600 requests per minute).

**Existing TF-002 realm.** Startup import skips an existing realm. In the
Keycloak admin console, create the OpenID Connect client scope `customer:self`,
enable **Include in token scope**, and assign it as **Default** to
`ticketflow-web`. In the client's dedicated scope, add an **Audience** mapper
with custom audience `ticketflow-api` included in access tokens. Under
**Client scopes → Evaluate**, choose a user with CLIENT and verify that the
access token contains `sub`, `aud`, `realm_access.roles` and `scope`.
If the role claim is missing, add a **User Realm Role** mapper with token claim
`realm_access.roles`, multivalued string, included in access tokens. Sign in
again to obtain the updated token. New local realms use the supplied JSON.

## Centralized configuration

Config Server reads the separate `ticketflow-config` Git repository on its
`main` branch. It expects `application.yml`, `customer-service.yml`, and
`api-gateway.yml` at the repository root. Publish configuration changes to
GitHub before using the remote URI; unpushed local commits are not available
to a remote Config Server.

From the TicketFlow root, start the services in separate terminals, in this order:

    export CONFIG_GIT_URI=https://github.com/aymenyassine/ticketflow-config.git
    ./mvnw -pl services/conf-server spring-boot:run
    ./mvnw -pl services/Discovery-server spring-boot:run
    ./mvnw -pl services/customer-service spring-boot:run
    ./mvnw -pl services/gateway-server spring-boot:run

Config Server runs on 8888; the clients require it at startup. Check the
configurations and the refreshable message with:

    curl http://localhost:8888/customer-service/default/main
    curl http://localhost:8888/api-gateway/default/main
    curl -H "Authorization: Bearer $ADMIN_TOKEN" http://localhost:8081/api/config/message

After a change to `ticketflow.message` is committed and pushed, refresh the
running customer instance with `curl -X POST -H "Authorization: Bearer $ADMIN_TOKEN" http://localhost:8081/actuator/refresh`.
Keep secrets out of the configuration repository.

## Who is this for?

Java developers who know Spring Boot basics and want to move into
microservices, and anyone preparing for backend or architecture interviews.

<!--
## Contributing

Contributions, issues and exercises are welcome. A `CONTRIBUTING.md` will be
added soon.
-->

## License

To be defined (MIT recommended for an educational project).

## Author

**AHAIDOUS Khadija**   | [GitHub](https://github.com/kahaidous>) · [LinkedIn](https://www.linkedin.com/in/khadijaahaidous)

## Kafka TF-018

Le module [`kafka-common`](kafka-common/README.md) fournit l'enveloppe DomainEvent, la validation des schémas, les topics, le publisher et le reader utilisés par Event et Payment. Les relais Outbox conservent les événements jusqu'à acquittement Kafka. Voir son README pour les propriétés, les tests et le rejeu DLQ.
