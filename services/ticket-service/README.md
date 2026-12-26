# TF-021 — Ticket Service

Java 21, Spring Boot 4.0.8, Spring Cloud 2025.1.2. Depuis la racine du dépôt, avec Docker Desktop démarré et un mot de passe administrateur Keycloak renseigné dans le fichier local .env, exécuter les commandes suivantes dans PowerShell.

```powershell
$env:JAVA_HOME = 'D:\jdk'
mvn -pl services/ticket-service -am verify
docker compose --env-file .env -f infra/docker-compose.yml up -d mysql kafka keycloak
```

Flyway gère les tables de ticket_service. Sur un volume MySQL déjà initialisé, appliquer une fois les instructions de création et de droits manquantes sans recréer les volumes.

```powershell
Get-Content infra/mysql/init.sql | Select-String 'ticket_service' | ForEach-Object { $_.Line } | docker compose --env-file .env -f infra/docker-compose.yml exec -T mysql sh -c 'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql -uroot'
```

## Identités et secrets

Le premier démarrage importe infra/keycloak/realm-ticketflow.json. Sur un realm existant, reporter les ajouts avec la console d'administration, sans supprimer le realm.

* Créer les scopes OIDC booking:internal et ticket:internal avec inclusion dans scope et audience ticketflow-api. Le client confidentiel ticket-service utilise le compte de service, le mapper sub et booking:internal par défaut. Ajouter ticket:internal aux scopes par défaut de booking-service. Conserver event:inventory.
* Pour le contrôle, créer le rôle STAFF et le mapper multivalué ticket_events du client ticketflow-web. Déclarer l’attribut utilisateur ticket_events dans le profil Keycloak, multivalué, modifiable uniquement par les administrateurs. Affecter à l’agent le rôle et un UUID d’événement par valeur. Renouveler le JWT après modification.
* Récupérer le secret de ticket-service dans Credentials. Générer une seule fois une clé aléatoire de 32 octets, la sauvegarder dans le gestionnaire de secrets et la partager entre toutes les instances. Un remplacement sans migration invalide les codes existants.

```powershell
# Première initialisation uniquement, PowerShell 7
$bytes = New-Object byte[] 32
[Security.Cryptography.RandomNumberGenerator]::Fill($bytes)
$env:TICKET_CODE_KEY = [Convert]::ToBase64String($bytes)
$env:TICKETFLOW_TICKET_CLIENT_SECRET = Read-Host 'Secret Keycloak ticket-service' -MaskInput
# Aux démarrages ultérieurs, restaurer aussi TICKET_CODE_KEY depuis le gestionnaire de secrets.
java -jar services/ticket-service/target/ticket-service-0.0.1-SNAPSHOT.jar
```

Config Server est facultatif pour Ticket (CONFIG_URL, port 8888, branche main). Démarrer Eureka (EUREKA_URL, port 8761), Customer et Booking selon le README racine. Sans découverte, définir BOOKING_URL et CUSTOMER_URL. Pour lancer Ticket dans Docker à la place du processus Java, conserver les variables secrètes dans la session PowerShell puis exécuter la commande suivante. Le profil suppose que Gateway, Config Server, Eureka, Booking (8084) et Customer (8081) tournent sur l’hôte Windows.

```powershell
docker compose --env-file .env -f infra/docker-compose.yml --profile ticket up -d --build ticket-service
```

## Contrôle fonctionnel

Utiliser une réservation confirmée par le parcours de paiement. Dans un autre terminal PowerShell 7, fournir les JWT de son propriétaire et d’un agent habilité. Ne pas afficher la réponse complète de /me. Un contrôle réussi consomme réellement un billet.

```powershell
$base = 'http://localhost:8087'
Invoke-RestMethod "$base/actuator/health"
$client = @{Authorization = 'Bearer ' + (Read-Host 'JWT client' -MaskInput)}
$staff = @{Authorization = 'Bearer ' + (Read-Host 'JWT agent' -MaskInput)}
$billets = Invoke-RestMethod "$base/api/v1/tickets/me" -Headers $client
$billets | Select-Object id, bookingId, eventId, status
$billet = $billets | Where-Object status -eq VALID | Select-Object -First 1
if ($billet) {
    $body = @{code = $billet.code} | ConvertTo-Json
    Invoke-RestMethod "$base/api/v1/tickets/verify" -Method Post -Headers $staff -ContentType application/json -Body $body
}
```

Via Gateway, préfixer les routes publiques par /ticket-service. La consultation interne GET /internal/v1/bookings/{bookingId}/ticket-usage exige azp=booking-service et SCOPE_ticket:internal. Booking ne permet actuellement que l’annulation d’une réservation PENDING et n’appelle donc pas ce contrôle avant une annulation de réservation confirmée.

## Contrats et limites

* La fiche et l’API réelle utilisent GET /internal/v1/bookings/{id}/confirmed. Le chemin /ticket-context du contrat cible Booking diffère. La réponse confirmée ajoute les lignes (id, eventId, quantity). Si elles sont absentes pour une ancienne réservation, seule la quantité globale est disponible, booking_line_id reste nul. Le numéro de place est un ordinal interne, unique par réservation.
* L’OpenAPI Ticket prime pour /api/v1/tickets/me sur /api/v1/me/tickets du document global. Le contrat initial ne décrit pas la remise du code QR ni le rôle par événement. Les champs facultatifs status et code, le rôle STAFF, ticket_events et le scope ticket:internal restent à ratifier. Le code est recalculé par HMAC à partir de l’UUID du billet. Seule son empreinte SHA-256 est conservée. Le code n’est transmis qu’au propriétaire pour un billet VALID, avec Cache-Control no-store. Aucun QR graphique ni changement frontend.
* Kafka valide BookingConfirmed avec kafka-common. BookingCancelled n’a pas de schéma dédié. Le lecteur commun valide l’enveloppe et la concordance de bookingId. Une annulation enregistrée bloque toute émission tardive et invalide les billets VALID. Un contrôle déjà accepté reste USED. La course est arbitrée dans la base Ticket à réception, sans transaction distribuée avec Booking.
* Le consumer tente trois fois les erreurs transitoires, puis envoie en booking.events.v1.ticket.dlq. Les messages invalides vont directement en DLQ. L’outbox enregistre un seul événement par billet, relu avec verrou et publié après commit. Après cinq échecs de publication, le relais cible ticket.events.v1.dlq et attend son accusé. Une panne entre acquittement Kafka et commit SQL peut redélivrer le même eventId. Les consommateurs doivent dédupliquer cet identifiant.
* En production, précréer les topics Kafka et DLQ si la création automatique est désactivée. Pour le socle local, activer ticketflow.kafka.topics.create si nécessaire. Les tests Testcontainers utilisent MySQL et Kafka réels avec Booking et l’endpoint de jeton simulés en HTTP.
