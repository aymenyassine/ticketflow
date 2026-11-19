# Contrats TicketFlow

Ces fichiers décrivent ce que les services échangent. Ouvrir le fichier OpenAPI du service pour connaître les paramètres, le corps de requête et les réponses de chaque opération.

| Service | Implémenté dans ce dépôt | CIBLE - à ratifier |
| --- | --- | --- |
| [Customer](openapi/customer.yaml) | Créer, lire et modifier son profil. Résoudre son identité en interne. | Vérifier son éligibilité et déterminer le destinataire autorisé. |
| [Event](openapi/event.yaml) | Gérer les lieux, catégories, brouillons et paliers tarifaires. Lister les événements publiés avec le filtre facultatif `venue`, ou lire un événement par son UUID. | Rechercher par texte ou ville et renvoyer une page. Voir `x-cible`. Retenir et libérer des places pour Booking. |
| [Booking](openapi/booking.yaml) | Créer, consulter, lister et annuler ses réservations. | Fournir les données de réservation à Payment et Ticket. |
| [Payment](openapi/payment.yaml) | | Créer une tentative, consulter son résultat et recevoir le webhook signé. |
| [Ticket](openapi/ticket.yaml) | | Lister les billets, vérifier un code opaque et consulter l’usage avant annulation. |

Une opération portant `x-statut: CIBLE - à ratifier` est une proposition. Dans Event, `x-cible` présente une évolution d’une route existante. Aujourd’hui, `GET /api/v1/events` renvoie directement un tableau. Passer à un objet paginé obligera les consommateurs à adapter leur lecture.

## Gestion du catalogue Event (TF-006)

Avec un jeton ORGANISATEUR ou ADMIN, passer par la Gateway avec le préfixe
`/event-service/api/v1/admin/events`. Les sous-routes `/venues` et `/categories`
acceptent GET et POST. Créer ou sélectionner les références, puis envoyer le
brouillon à la route principale. Exemple de corps avec des identifiants à remplacer :

```json
{
  "title": "Concert à Rabat", "description": "Concert du soir",
  "venueId": "00000000-0000-4000-8000-000000000001",
  "categoryId": "00000000-0000-4000-8000-000000000002",
  "startsAt": "2030-06-01T19:00:00Z", "endsAt": "2030-06-01T21:00:00Z",
  "capacity": 100,
  "tiers": [
    {"name": "Standard", "price": 100, "capacity": 80, "maxPerOrder": 4,
     "salesStart": "2030-04-01T00:00:00Z", "salesEnd": "2030-06-01T18:00:00Z"},
    {"name": "VIP", "price": 200, "capacity": 20, "maxPerOrder": 2,
     "salesStart": "2030-04-01T00:00:00Z", "salesEnd": "2030-06-01T18:00:00Z"}
  ]
}
```

Pour remplacer un brouillon, utiliser PUT sur `/{id}` et renvoyer la `version` lue.
Publier via POST sur `/{id}/publish`, fermer via POST sur `/{id}/close`.
Le catalogue public expose les tarifs actifs et le prix minimum. La capacité
représente la configuration de vente. La gestion des quantités disponibles relève
de TF-008. Les anciens appels à tarif unique (`venue`, `price`) restent utilisables.
Les migrations Flyway du service Event initialisent un schéma neuf ou ajoutent les
tables du catalogue à la base Event de TF-010. Un ancien événement conserve ses
données et peut passer au format catalogue lors de la modification d’un brouillon.

## Conventions REST

Les corps de requête et de réponse utilisent JSON (`application/json`). Les dates et heures sont exprimées en UTC au format ISO 8601, par exemple `2026-01-31T10:15:30Z`.

Pour les opérations paginées proposées, `page` commence à 0 et `size` vaut 20 par défaut (de 1 à 50). La convention proposée pour `sort` est `champ,asc` ou `champ,desc`. Exemple cible pour le catalogue : `?page=0&size=10&sort=startsAt,asc`.

Les routes protégées utilisent un **Bearer JWT**. Le serveur déduit le propriétaire du sujet authentifié. Booking exige actuellement un `customerId` à la création et le compare à l’identité résolue auprès de Customer. Un identifiant différent entraîne un 404. Les consultations publiques du catalogue sont accessibles sans authentification.

Les routes `/internal/v1/...` sont réservées aux appels entre services et ne doivent pas être exposées par la passerelle publique. Pour résoudre l’identité via `GET /internal/v1/customers/me`, le jeton délégué doit porter le rôle CLIENT et la portée `customer:self`.

### Erreurs

Le format convenu pour un corps d’erreur est `ProblemDetail` (`application/problem+json`). Il comprend le statut HTTP et peut fournir `type`, `title`, `detail` et `instance`. Les refus d’authentification ou d’autorisation peuvent être émis directement par la couche de sécurité sans corps JSON.

| Code | Signification |
| --- | --- |
| 400 | Paramètre ou corps de requête invalide. |
| 401 | Authentification absente ou invalide. |
| 403 | Droits insuffisants. |
| 404 | Ressource introuvable ou masquée pour le client connecté. |
| 409 | Conflit métier, par exemple des places devenues indisponibles. |
| 500 | Erreur interne inattendue. |
| 503 | Service dépendant indisponible lors d’un appel de Booking. |

## Messages Kafka proposés

**CIBLE - à ratifier.** Chaque message utilise [l’enveloppe commune](events/envelope.schema.json) et un schéma spécialisé dans `events/`. Les fichiers utilisent JSON Schema 2020-12. Le validateur doit pouvoir résoudre `envelope.schema.json` depuis le même dossier. La configuration Kafka relève de TF-018.

| Champ | Signification |
| --- | --- |
| `eventId` | UUID unique du message logique, conservé en cas de nouvelle livraison. |
| `eventType` | Nom exact du type, par exemple `BookingConfirmed`. |
| `version` | Version du contrat de ce type. Les schémas actuels valident la version 1. |
| `occurredAtUtc` | Instant du fait métier, en UTC avec suffixe Z. |
| `aggregateId` | UUID de l’objet métier à l’origine du message. |
| `correlationId` | UUID commun aux messages du même parcours métier. |
| `payload` | Données propres au type de message. |

Dans [l’exemple BookingConfirmed](examples/BookingConfirmed.example.json), `aggregateId` reprend `payload.bookingId` et `payload.eventId` désigne le spectacle réservé. Pour PaymentSucceeded, TicketIssued et EventPublished/EventClosed, l’agrégat correspond respectivement à `payload.paymentId`, `payload.ticketId` et `payload.eventId`. Le producteur garantit cette correspondance. La création actuelle d’une réservation renvoie `PENDING`. BookingConfirmed décrit une confirmation future.

**Échec de paiement.** Payment propose de publier `PaymentFailed` lorsque la tentative passe à `FAILED`. Comme pour `PaymentSucceeded`, `aggregateId` reprend `payload.paymentId`. Booking utilise `payload.bookingId` pour retrouver le hold. Si l’échec concerne la tentative en cours et que les places sont encore retenues, Booking demande leur libération à Event. Une livraison en double ou l’échec tardif d’une tentative remplacée ne doit pas libérer les places d’une autre tentative. [Schéma](events/PaymentFailed.schema.json) · [Exemple complet](examples/PaymentFailed.example.json)

**NotificationRequested — proposition à discuter en équipe.** Je propose de reporter cet événement après la version 1. Le parcours de paiement et de libération des places dispose déjà des informations nécessaires. Avant de définir le message de notification, l’équipe doit convenir du service qui le publie, du service qui l’envoie au destinataire et des données minimales à transmettre.

### Compatibilité et traitement des erreurs

En version 1, un producteur peut ajouter un champ facultatif. Les consommateurs ignorent les champs inconnus. Renommer ou supprimer un champ obligatoire, en changer le sens ou le type, restreindre ses valeurs admises ou ajouter un champ obligatoire exige une nouvelle version. Garder la lecture de la version précédente pendant la migration. Adam vérifie la compatibilité avec les producteurs et consommateurs.

Le consommateur déduplique par `eventId`. Un message déjà traité est acquitté sans répéter son effet métier. JSON illisible, champ obligatoire absent, format invalide, type ou version non pris en charge et refus métier définitif sont des erreurs permanentes. Les signaler pour diagnostic sans relancer automatiquement le même message. Une indisponibilité temporaire peut être réessayée selon la politique du socle TF-018.

### Échanges internes proposés

Booking demande un hold à Event avant de sauvegarder la réservation. Si la sauvegarde échoue, Booking libère le hold. Les requêtes, réponses et règles d’idempotence figurent dans [event.yaml](openapi/event.yaml). Payment et Ticket lisent chacun leur vue de la réservation dans [booking.yaml](openapi/booking.yaml). Avant une annulation, Booking consulte l’usage des billets auprès de [Ticket](openapi/ticket.yaml).

### Rejouer les tests

Avec Java 21, Maven et Node.js 20 ou plus récent, exécuter depuis la racine du dépôt :

```sh
cd tests/contracts
npm install
npm test
cd ../..
```

Maven appelle les contrôleurs avec MockMvc et enregistre leurs réponses JSON dans le
dossier `target/` de chaque service. Le test Node lit le schéma de la réponse pour
la route, la méthode et le statut concernés : création Booking (201), profil Customer
(200) et liste Event (200). Le catalogue contient au moins un événement publié pour
que le test valide aussi les éléments du tableau. Après un `mvn verify`, la commande
`node --test tests/contracts/controller-responses.test.cjs` permet de revérifier
les mêmes réponses, par exemple après un changement de nom de champ dans le YAML.

Le test contrôle les cinq OpenAPI avec le schéma officiel de la série 3.0, les références et la proposition de recherche paginée. Le schéma officiel est téléchargé au lancement. Pour un test hors ligne, définir `OPENAPI_SCHEMA_FILE` avec le chemin d’une copie du schéma du 18 octobre 2024.

Le test Kafka valide l’enveloppe commune, les six types de messages et les deux exemples fournis. Il vérifie que l’exemple `PaymentFailed` passe et que retirer `bookingId` ou `paymentId` du payload le rend invalide. Pour chaque type, il exige aussi le rejet d’un message privé de `correlationId` et l’acceptation d’un champ facultatif supplémentaire.
