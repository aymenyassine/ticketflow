# Booking Service

Le service crée, consulte et annule les réservations du client authentifié.
Il utilise OpenFeign pour consulter Customer et le catalogue Event.

## API

### TF-013 et TF-014 - Hold, compensation et expiration

Pour une réservation avec tarif (`tierId`), Event détient le stock. Booking enregistre
son intention, demande un hold à Event, puis sauvegarde la réservation et la référence
du hold. Les appels HTTP ont lieu hors transaction de base de données.

- **La sauvegarde échoue** : `InventoryCompensationService` demande la libération.
- **Event ne répond pas** : la libération reste `RELEASE_PENDING` et un job la reprend
  après 30 s, puis avec un délai doublé à chaque essai, plafonné à 10 min. Elle passe à
  `RELEASED` seulement si Event l'accepte ou ne connaît pas le hold.
- **Booking s'arrête** : le job reprend les intentions restées en suspens après 2 min.
  L'expiration du hold dans Event reste le filet de sécurité.
- **Le délai de paiement passe** : la réservation apparaît `EXPIRED` dès la lecture,
  puis le job enregistre l'expiration et demande la libération des places.
- **La confirmation est interrompue** : elle reste `COMMITTING` et reprend avec le
  même paiement. Un autre paiement est refusé (409). Si Event refuse (404 ou 409) après
  l'échéance, la réservation expire et les places déjà confirmées sont restituées.

Une confirmation n'est jamais abandonnée faute de réponse d'Event, ni la libération d'un
hold pour lequel un paiement a été mémorisé : les essais continuent, au plus toutes les
10 min, et une erreur est journalisée une fois, au 20e essai. Sans paiement mémorisé, une
libération s'arrête à l'échéance du hold (`EXPIRED`). Si Event la refuse par un 409, elle
passe à `FAILED` après 20 essais et demande une intervention.

| `holdState` interne | Sens |
| --- | --- |
| `REQUESTED` | Demande enregistrée, résultat pas encore connu |
| `HELD` | Places retenues pour une réservation enregistrée |
| `COMMITTING` | Confirmation à terminer |
| `COMMITTED` | Places confirmées |
| `RELEASE_PENDING` | Libération à faire ou à reprendre |
| `RELEASED` | Places libérées ou restituées, ou hold inconnu d'Event |
| `EXPIRED` | Libération non acquittée, mais échéance du hold passée |
| `REJECTED` | Demande refusée par Event ou jamais envoyée |
| `FAILED` | Libération refusée 20 fois sans paiement connu : intervention requise, erreur dans les logs |

`GET /api/v1/bookings/{id}/hold` n'expose ni `REQUESTED`, ni `REJECTED`, ni `FAILED`,
ni aucun identifiant de hold. Une libération `FAILED` y apparaît `RELEASE_PENDING`.

| Réglage | Rôle |
| --- | --- |
| `TICKETFLOW_BOOKING_CLIENT_SECRET` | Secret du client `booking-service` (scope `event:inventory`), hors Git |
| `ticketflow.booking.inventory-job.enabled` | Active le job de reprise et d'expiration (`true` par défaut) |
| `ticketflow.booking.inventory-job.delay` | Pause entre deux passages (`PT30S` par défaut) |
| `ticketflow.booking.inventory-job.retention` | Conservation des références sans réservation avant purge (`P7D` par défaut) |

À chaque passage, le job purge au plus 500 références `REJECTED`, `RELEASED` ou `EXPIRED`
dont la réservation n'a jamais été enregistrée et dont le dernier changement d'état
dépasse ce délai. Les références d'une réservation enregistrée sont conservées.

Après paiement, `POST /internal/v1/bookings/{id}/confirm?paymentId=...` confirme les
places. La route exige le rôle ADMIN ou le scope `booking:internal`.

### Erreurs

Les erreurs métier et techniques utilisent `ProblemDetail`, sans détail interne.

| Code | Cas |
| --- | --- |
| 409 | Conflit métier. Lors de deux envois simultanés avec la même clé, l'un peut recevoir un 409 : le renvoyer avec la même clé restitue la réservation créée. |
| 500 | Erreur inattendue |
| 503 | Customer ou Event indisponible, base de données indisponible, jeton de service impossible à obtenir ou refusé par Event. Réessayer avec la même clé, ou le même `paymentId` pour une confirmation. |

### Schéma de base de données

Flyway gère le schéma au démarrage :

- `V1__existing_bookings.sql` crée les tables d'origine sur une base neuve.
- `V2__hold_compensation.sql` crée `inventory_hold_reference`, ajoute
  `confirmation_payment_id` et étend les valeurs de `status`.

Avec `baseline-on-migrate: true`, une base qui contient déjà des tables mais aucun
historique Flyway est marquée en V1 : seul V2 y est exécuté. Le `ddl-auto: update` de
`ticketflow-config` reste actif et complète ensuite les colonnes ou index manquants.
Une base non vide qui ne contient pas `simple_bookings` n'est pas prise en charge : V1
serait ignoré et V2 échouerait. Dans ce cas, repartir d'une base vide.
Les tests désactivent Flyway et utilisent H2 ; ils ne vérifient pas ces migrations.

### Limites

- Tant que TF-019 n'est pas livré, Booking ne consomme pas `PaymentSucceeded` et aucun
  service n'appelle `/confirm`. **Une réservation payée est donc expirée par le job à
  l'échéance du hold**, et ses places sont libérées.
- Le realm Keycloak du dépôt n'attribue pas encore le scope `booking:internal`. D'ici là,
  seul le rôle ADMIN peut appeler `/confirm`.
- Le remboursement d'un paiement dont la confirmation est définitivement refusée ne
  relève pas de Booking.

### Routes personnelles

Les routes exigent le rôle CLIENT. Via la Gateway, ajouter le préfixe `/booking-service`.

| Méthode | Chemin | Action |
| --- | --- | --- |
| POST | `/api/v1/bookings` | Créer une réservation PENDING |
| GET | `/api/v1/bookings/{id}` | Consulter sa réservation |
| GET | `/api/v1/bookings/me` | Lister ses réservations |
| GET | `/api/v1/bookings/customer/{customerId}` | Lister ses réservations |
| GET | `/api/v1/bookings/{id}/hold` | Suivre le statut, l'échéance et l'état des places |
| POST | `/api/v1/bookings/{id}/cancel` | Annuler sa réservation (répétition sans effet) |

```json
{
  "customerId": 1,
  "eventId": "11111111-1111-1111-1111-111111111111",
  "quantity": 2
}
```

Le prix et le titre viennent du catalogue public Event. La quantité doit être entre
1 et 10. Ajouter `tierId`, ou utiliser `lines` pour plusieurs catégories (10 places au
total), afin de retenir les places dans Event. Sans `tierId`, Booking utilise encore son
inventaire local, qui ne modifie pas le stock Event.
Envoyer un en-tête `Idempotency-Key` pour pouvoir répéter la demande sans doublon.

## Intégration Customer TF-009

À la création, Booking appelle `/internal/v1/customers/me/eligibility` en déléguant
le bearer uniquement à Customer. Le jeton doit contenir CLIENT et `customer:self`.
Le `customerId` demandé doit correspondre à l'identité retournée. Un profil fermé
ou non éligible entraîne 409 avant tout accès au catalogue ou à l'inventaire.
Une décision manquante ne permet pas de créer une réservation.

Les lectures et annulations utilisent toujours `/internal/v1/customers/me`, qui
retourne seulement `{id}`. Elles restent accessibles après fermeture du profil.
Le catalogue public Event ne reçoit pas le bearer du client.

La vérification d'éligibilité est ponctuelle. Une fermeture concurrente ne provoque
pas l'annulation automatique d'une création déjà en cours. Déployer Customer avant
cette version de Booking.

## Lancer et tester

Les paramètres de connexion MySQL et d'Eureka viennent de Config Server. Démarrer
l'infrastructure, Config Server, Eureka, Customer et Event avant Booking.

```sh
./mvnw -pl security-common -am install -DskipTests
./mvnw -pl services/booking-service spring-boot:run
```

Les tests autonomes utilisent H2 et des clients distants simulés.

```sh
./mvnw -pl services/booking-service -am test
```

## Démonstration TF-014

1. Démarrer l'infrastructure, Config Server, Eureka, la Gateway, Customer, Event et Booking.
2. Importer `TicketFlow-TF014.postman_collection.json` et renseigner `clientToken`,
   `customerId`, `eventId` et `tierId` localement.
3. Exécuter la collection : création, répétition, lecture de l'état, deux annulations.
4. Pour voir une compensation en attente : créer une réservation, arrêter Event, puis
   annuler. La réponse est 200 et `/hold` indique `RELEASE_PENDING`. Redémarrer Event
   avant l'échéance du hold : le job le fait passer à `RELEASED`.

L'écran Angular `/bookings/{id}` affiche le même état pour un client connecté.
