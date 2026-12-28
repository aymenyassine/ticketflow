# TF-018 — socle Kafka

`kafka-common` est une bibliothèque Maven JAR Java 21. Elle fournit l'enveloppe, la validation des contrats TF-003, la lecture et la publication. Elle ne possède ni application, ni base de données, ni consommateur actif. Event et Payment l'importent explicitement.

```mermaid
flowchart LR
  A[Transaction métier] --> B[Outbox locale]
  B --> C[DomainEventPublisher]
  C --> K[Topic métier]
  K --> R[DomainEventReader]
  R --> D[Déduplication locale]
  D --> M[Effet métier]
  R --> T[Retry topics]
  T --> Q[DLQ]
```

## Topics et responsabilités

| Topic | Producteur / usage |
| --- | --- |
| `event.events.v1` | EventPublished, EventClosed |
| `booking.events.v1` | Événements Booking ; Payment lit les compensations |
| `payment.events.v1` | PaymentSucceeded, PaymentFailed, PaymentRefunded |
| `payment.events.v1.dlq` | Échecs de publication de l'Outbox Payment |
| `ticket.events.v1` | Réservé au Ticket Service |
| `notification.requests.v1` | Optionnel ; contrat NotificationRequested reporté |

`KafkaTopicsConfig` déclare les quatre topics métier et la DLQ Outbox Payment lorsque `ticketflow.kafka.topics.create=true` est défini **sur Event Service seulement**. Trois partitions et un réplica par défaut, configurables via `ticketflow.kafka.topics.partitions` et `ticketflow.kafka.topics.replicas`. Le topic de notification requiert aussi `ticketflow.kafka.topics.notification=true`. KafkaAdmin crée les topics absents sans supprimer les données existantes. Les retry topics du consommateur Payment sont déclarés par Spring Kafka. Les noms attendus sont `booking.events.v1.payment.retry-1000`, `...retry-2000`, `...retry-4000`, et `booking.events.v1.payment.dlq`. Vérifier les noms exacts dans Kafka UI après démarrage, car Spring Kafka gère les suffixes.

## Contrat JSON

`DomainEvent<T>` contient `eventId`, `eventType`, `version` (1), `occurredAtUtc` (ISO-8601 UTC avec `Z`), `aggregateId`, `correlationId`, `payload`. Les schémas de `contracts/events` sont inclus comme ressources Maven dans le JAR. `DomainEventValidator` les charge une fois. Il valide l'enveloppe, le payload spécialisé et les relations d'identifiants définies par TF-003. Les champs additionnels restent admis. Un type inconnu, une version non prise en charge et un message malformé lèvent `InvalidEventException`.

BookingCancelled, BookingExpired et PaymentRefunded restent acceptés pour la compatibilité avec Payment. Leur enveloppe et leurs identifiants essentiels sont vérifiés ; **leurs schémas spécialisés restent à ratifier avec Islam**. Aucun contrat métier supplémentaire n'est créé ici.

## Intégrer le module

Ajouter au `pom.xml` du service :

```xml
<dependency>
  <groupId>com.ticketflow</groupId><artifactId>kafka-common</artifactId>
  <version>${project.version}</version>
</dependency>
```

Importer `@Import(TicketFlowKafkaConfiguration.class)` sur l'application. La propriété `ticketflow.kafka.enabled=false` désactive les beans communs pour les tests sans Kafka. Importer aussi `KafkaTopicsConfig` uniquement dans le service responsable de l'administration des topics, puis activer sa propriété. Le module utilise le `KafkaTemplate<String, String>` créé par Spring Boot. Garder `acks=all`, l'idempotence producteur et les timeouts bornés des services.

## Publier et consommer

```java
DomainEvent<JsonNode> event = DomainEvent.fromOutbox(id, type, 1, occurredAt,
        aggregateId, correlationId, json.readTree(payloadJson));
publisher.publish("payment.events.v1", event).get(8, TimeUnit.SECONDS);
// Marquer la ligne Outbox envoyée seulement après cet acquittement.
```

La clé Kafka est `aggregateId`. Conserver l'`eventId` et `occurredAtUtc` persistés lors d'une nouvelle tentative. La publication directe dans une transaction métier est à éviter : écrire d'abord dans l'Outbox locale.

```java
@KafkaListener(topics = "booking.events.v1", groupId = "payment-service")
void receive(String raw) {
    DomainEvent<JsonNode> event = reader.read(raw);
    if (!"BookingCancelled".equals(event.eventType())) return;
    paymentService.handleBookingCompensationEvent(event.eventId(), event.eventType(),
            UUID.fromString(event.payload().path("bookingId").asString()), event.correlationId());
}
```

Chaque service qui doit recevoir le même événement utilise son propre group ID. Un événement valide sans rapport avec le consommateur est ignoré avec succès.

## Idempotence, retry et DLQ

Payment revendique `eventId` dans `payment_processed_events` avant l'effet métier, dans **la même transaction MySQL**. L'index primaire arbitre deux consommateurs concurrents. Une violation d'unicité vérifiée est un doublon acquitté ; les autres erreurs SQL remontent. Un rollback annule la revendication et l'effet métier. La clé actuelle est globale au consommateur Payment ; si plusieurs traitements indépendants doivent lire le même événement dans ce service, utiliser une clé `(consumer_name, event_id)` via une nouvelle migration Flyway.

`@RetryableTopic` sur le consommateur Payment donne une tentative initiale et trois retries à 1, 2 et 4 secondes. `InvalidEventException` va directement en DLQ, même lorsqu'elle est encapsulée par Spring Kafka. Les erreurs techniques remontent et épuisent les retries. Spring Kafka conserve le corps et la clé du record, et renseigne les en-têtes `kafka_original-topic`, `kafka_original-partition`, `kafka_original-offset` et les informations d'exception lors du transfert. Si la republication échoue, le transfert ne doit pas être considéré comme acquitté. Ne pas ajouter une seconde politique de retry bloquant au même listener. Les retries non bloquants peuvent changer l'ordre observé entre événements d'un même agrégat.

L'Outbox Payment possède une **DLQ distincte**, `payment.events.v1.dlq`, après son propre plafond `ticketflow.payment-outbox.max-attempts`. Une ligne n'est marquée `dead_lettered` qu'après confirmation de publication. Si la DLQ échoue, la ligne reste récupérable et les autres lignes sont encore examinées au cycle courant. La DLQ reçoit l'enveloppe originale lorsqu'elle peut être construite ; si le JSON du payload est illisible, elle reçoit ce contenu brut pour diagnostic.

## Exploitation locale

```powershell
docker compose --env-file .env -f infra/docker-compose.yml --profile tools ps
$env:MAVEN_OPTS='-Duser.home=C:\Users\Adam'
mvn -pl kafka-common -am clean verify
mvn -pl services/event-service,services/payment-service -am verify
mvn clean verify
Set-Location tests/contracts
npm.cmd ci
npm.cmd test
Set-Location ../..
```

Kafka UI : <http://localhost:8090>. Ouvrir le cluster `ticketflow`, inspecter les topics, la clé, l'enveloppe et les en-têtes DLQ. Pour un rejeu contrôlé, identifier la cause dans la DLQ, corriger le producteur ou la dépendance, puis republier **une seule fois** le corps d'origine avec la clé d'origine vers le topic métier. Garder le même `eventId` et `correlationId`. Vérifier ensuite l'état de la table de déduplication et les offsets du groupe. Ne pas vider la DLQ avant confirmation.

Décisions à confirmer : contrats BookingCancelled, BookingExpired, PaymentRefunded avec Islam ; activation du topic NotificationRequested avec Basma ; noms et groupes définitifs avec Ismail et Ayman ; responsabilité permanente de l'administration des topics. Les tests producteur/lecteur et retry/DLQ utilisent des brokers KRaft isolés. Les essais concurrents sur MySQL Testcontainers restent à compléter avant validation de la garantie transactionnelle en conditions réelles.
