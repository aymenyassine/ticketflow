# Booking Service

Le service crée, consulte et annule les réservations du client authentifié.
Il utilise OpenFeign pour consulter Customer et le catalogue Event.

## API

### TF-013 - OpenFeign et inventaire Event

Pour une reservation avec tarif, Booking cree un hold atomique dans Event avant
de sauvegarder la reservation. En cas d'echec de sauvegarde, il appelle `release`;
l'expiration du hold Event reste le filet de securite. Les appels d'inventaire
utilisent un jeton client-credentials `booking-service` avec le scope
`event:inventory`, configure par `TICKETFLOW_BOOKING_CLIENT_SECRET`.

Apres paiement, Payment peut appeler
`POST /internal/v1/bookings/{id}/confirm?paymentId=...` pour demander le commit
idempotent du hold.

Les routes exigent le rôle CLIENT. Via la Gateway, ajouter le préfixe `/booking-service`.

| Méthode | Chemin | Action |
| --- | --- | --- |
| POST | `/api/v1/bookings` | Créer une réservation PENDING |
| GET | `/api/v1/bookings/{id}` | Consulter sa réservation |
| GET | `/api/v1/bookings/customer/{customerId}` | Lister ses réservations |
| POST | `/api/v1/bookings/{id}/cancel` | Annuler sa réservation |

```json
{
  "customerId": 1,
  "eventId": "11111111-1111-1111-1111-111111111111",
  "quantity": 2
}
```

Le prix et le titre viennent du catalogue public Event. La quantité doit être entre
1 et 10. L'inventaire actuel est local à Booking ; il ne modifie pas encore le stock
Event. Les holds distribués relèvent de TF-008/TF-013.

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
