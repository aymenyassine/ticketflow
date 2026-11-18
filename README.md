# TicketFlow

**A hands-on reference project for learning Spring Cloud and microservices, built around a real-world ticket booking platform.**

TicketFlow is an open-source educational project that takes you from
"what is a microservice?" to building resilient, event-driven, observable
distributed systems with the Spring ecosystem.

Instead of yet another e-commerce demo, it tackles problems that naturally
require distributed-systems patterns: limited seat inventory, concurrent
bookings, unreliable payment providers, and asynchronous notifications.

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
PostgreSQL · Docker / Docker Compose · Spring AI (later)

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
    mvn clean verify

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
    curl http://localhost:8081/api/config/message

After a change to `ticketflow.message` is committed and pushed, refresh the
running customer instance with `curl -X POST http://localhost:8081/actuator/refresh`.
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
