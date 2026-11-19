# Customer Service — TF-009

Le service possède le profil métier, les préférences et le statut du client.
Keycloak gère l'authentification ; le sujet `sub` du JWT lie le compte au profil.
L'identifiant numérique Customer reste celui utilisé par Booking.

## Réalisation

- Consultation et modification du profil personnel, avec validation et normalisation.
- Préférences : langue `fr`, `en` ou `ar`, e-mails transactionnels et informatifs.
- Fermeture logique idempotente, date de fermeture et arrêt des notifications.
- Refus des modifications et des nouvelles réservations après fermeture.
- Routes internes minimales pour l'identité, l'éligibilité et le destinataire autorisé.
- Contrôle des droits dans Customer et Gateway ; aucun identifiant fourni par le client sur `/me`.
- Migrations Flyway pour PostgreSQL et MySQL ; profil PostgreSQL local.
- Tests métier, REST, concurrence, autorisations, migrations et contrats OpenAPI.

## API

Préfixer les routes publiques par `/customer-service` en passant par la Gateway.
Les chemins `/internal` se contactent directement entre services.

| Méthode | Route | Droit et résultat |
| --- | --- | --- |
| POST | `/api/v1/customers/me` | CLIENT : crée son profil, 201 ; identité ou e-mail déjà utilisé, 409 |
| GET | `/api/v1/customers/me` | CLIENT : lit son profil, même fermé |
| PUT | `/api/v1/customers/me` | CLIENT : remplace prénom, nom, e-mail de contact et téléphone |
| DELETE | `/api/v1/customers/me` | CLIENT : ferme son profil, 204 ; répéter renvoie encore 204 |
| GET / PUT | `/api/v1/customers/me/preferences` | CLIENT : lit ou remplace ses préférences |
| GET | `/internal/v1/customers/me` | CLIENT + `customer:self` : `{id}`, y compris après fermeture |
| GET | `/internal/v1/customers/me/eligibility` | CLIENT + `customer:self` : `{customerId, active, bookingAllowed}` |
| GET | `/internal/v1/customers/{id}/notification-recipient?purpose=TRANSACTIONAL` | Compte de service Notification + `customer:notify` : `{email}` si autorisé |

Les routes administratives existantes `/api/v1/customers` et `/{id}` restent
réservées à ADMIN. **DELETE `/{id}` ferme désormais le profil sans effacer la ligne.**
PUT `/{id}/identity/{subject}` lie un ancien profil actif à son utilisateur Keycloak ;
une liaison déjà identique est acceptée, une réaffectation est refusée.

Les erreurs métier utilisent `ProblemDetail` : 400 pour la validation,
404 si le profil n'existe pas, 409 pour un conflit ou une modification après fermeture.
La sécurité peut renvoyer 401/403 sans corps JSON.

## Préférences et confidentialité

Exemple de remplacement complet :

```json
{
  "locale": "fr",
  "transactionalEmails": true,
  "informationalEmails": false
}
```

Les trois champs sont obligatoires : un champ oublié ne vaut pas implicitement `false`.
Les valeurs par défaut sont `fr`, `true`, `false`, également pour les anciens profils.
TRANSACTIONAL désigne les confirmations, rappels et changements liés aux réservations.
INFORMATIONAL désigne les communications facultatives, désactivées par défaut.
Chaque catégorie respecte son propre désabonnement ; il n'existe pas d'exception
pour envoyer un e-mail transactionnel après désabonnement dans cette version.

La route de destinataire exige une finalité explicite et vérifie le statut et la
préférence correspondante avant de retourner l'e-mail. Elle renvoie 403 sans
adresse si l'envoi est refusé. Notification doit refaire cette vérification avant
chaque tentative d'envoi ; il ne doit pas réutiliser une ancienne adresse mise en cache.
Le contrat ne couvre actuellement que le canal e-mail, pas SMS ni Telegram.

Aucun DTO public n'expose la liaison Keycloak. Un client ne peut pas modifier
`id`, `keycloakSubject`, `status`, `closedAt` ou `createdAt` par une requête de profil.
Les noms et le téléphone sont nettoyés ; l'e-mail est normalisé en minuscules.
L'e-mail de contact ne modifie pas l'identifiant de connexion Keycloak.

## Fermeture et conservation

La première fermeture passe le profil de ACTIVE à CLOSED, fixe `closedAt` et
met les deux préférences d'e-mail à `false`. Les appels suivants ne changent pas
cette date. La liaison Keycloak et l'e-mail restent réservés : POST `/me` ne peut
pas recréer le profil sous le même sujet après fermeture.

Les écritures de profil, de préférences et de fermeture verrouillent la même
ligne dans une transaction. Une mise à jour concurrente ne peut donc pas effacer
la fermeture. La contrainte unique du sujet protège également les créations concurrentes.

La fermeture **ne supprime ni l'utilisateur Keycloak ni ses réservations**.
La ligne Customer et ses coordonnées sont conservées, accessibles au propriétaire
et à ADMIN. Aucune purge, anonymisation automatique ou durée légale n'est inventée :
la durée et la procédure de conservation restent à définir avec l'équipe avant un
usage réel. Le statut CLOSED interdit les mises à jour, y compris par ADMIN.

Booking vérifie l'éligibilité lors d'une nouvelle demande. La résolution d'identité
reste utilisable pour lire ou annuler une réservation historique. Cette vérification
est ponctuelle : une réservation déjà en cours au moment exact de la fermeture
n'est pas annulée par une transaction distribuée. Une garantie plus forte demanderait
un protocole métier partagé avec Booking.

Aucun événement Customer n'étant défini dans les contrats Kafka actuels, TF-009
n'ajoute pas de producteur Kafka. Les arbitrages de préférences, de conservation et
le contrat destinataire sont à relire avec Islam et Ayman ; TF-020 réalise l'envoi.

## Lancer avec ton PostgreSQL local

Prérequis : JDK 21 complet, Maven Wrapper et PostgreSQL. Keycloak reste nécessaire
pour appeler les routes protégées. Les tests automatisés utilisent des JWT de test.

1. Si ta base existe, conserve-la et indique son URL. Sinon, crée une base dédiée
   `customer_service`. Un Compose optionnel est fourni : dans le `.env` **à la racine**,
   renseigne `CUSTOMER_DB_PASSWORD` et éventuellement `CUSTOMER_DB_USERNAME`.

   ```sh
   docker compose --env-file .env -f infra/docker-compose.postgres.yml up -d --wait
   ```

   Le port est 5432. Si occupé, définis `CUSTOMER_DB_PORT=5433` dans `.env` puis adapte
   aussi `CUSTOMER_DB_URL`. Le volume conserve les données ; changer le mot de passe
   dans `.env` ne change pas celui d'une base déjà initialisée.

2. Si Keycloak n'est pas lancé, démarre le service existant avec le mot de passe
   d'administration déjà prévu dans ton `.env` :

   ```sh
   docker compose --env-file .env -f infra/docker-compose.yml up -d --wait keycloak
   ```

3. Installe le module partagé depuis la racine du projet :

   ```sh
   ./mvnw -pl security-common -am install -DskipTests
   ```

4. Dans la configuration de lancement IntelliJ de `CustomerServiceApplication`,
   choisis le profil actif `local-postgres` et ces variables d'environnement :

   ```text
   CUSTOMER_DB_URL=jdbc:postgresql://localhost:5432/customer_service
   CUSTOMER_DB_USERNAME=ticketflow
   CUSTOMER_DB_PASSWORD=<ton mot de passe local>
   ```

   Spring ne charge pas automatiquement le `.env` utilisé par Docker Compose.
   Il faut bien définir ces variables pour le processus Java aussi.
   Le profil utilise le port 8081, désactive Config Server et Eureka, et garde la
   validation JWT. Pour rejoindre une découverte locale déjà lancée, active
   `EUREKA_CLIENT_ENABLED=true` et adapte `EUREKA_URL` si nécessaire.

   En terminal, une fois les mêmes variables exportées :

   ```sh
   ./mvnw -pl services/customer-service spring-boot:run -Dspring-boot.run.profiles=local-postgres
   ```

   Sous PowerShell, utilise `./mvnw.cmd` et définis les variables avec
   `$env:CUSTOMER_DB_PASSWORD = "<ton mot de passe local>"`.

Les tables sont créées par Flyway et leur structure est vérifiée par Hibernate.
Le service choisit les migrations `postgresql` ou `mysql` selon son URL JDBC.
Ne lance pas le script MySQL contre PostgreSQL.

## Base Customer déjà existante

Si l'ancienne version a créé `customers` avec `ddl-auto=update`, la base peut ne
pas avoir de table `flyway_schema_history`. Après sauvegarde et vérification que
ce schéma correspond à l'ancienne entité du dépôt, ajoute temporairement
`CUSTOMER_DB_BASELINE_ON_MIGRATE=true` au lancement.

Flyway pose le baseline 1 et exécute V2 : ajout du statut, de la date de fermeture
et des préférences avec valeurs initiales, sans supprimer de client ni de liaison.
Retire ensuite la variable. Sur une base vide, n'active pas cette option : V1 et V2
s'exécutent normalement. Si un historique Flyway existe déjà, compare ses versions
avant de lancer ; ne supprime pas cet historique pour forcer la migration.

Pour la configuration MySQL partagée, conserve les paramètres de connexion du
Config Server et mets `spring.jpa.hibernate.ddl-auto=validate` dans
`ticketflow-config/customer-service.yml`. Ce dépôt distant n'est pas inclus dans
l'archive et n'est pas modifié par TF-009. Les deux moteurs ne partagent pas une base.

## Compte de service Notification

Le futur module Notification devra obtenir un jeton par `client_credentials`.
Dans le realm `ticketflow`, configure un client confidentiel `notification-service` :

1. Active l'authentification du client et les comptes de service ; désactive les
   flux de connexion utilisateur pour ce client.
2. Crée le scope OIDC `customer:notify`, active son inclusion dans le champ `scope`,
   et affecte-le comme scope par défaut **uniquement à ce client**.
3. Ajoute le mapper d'audience `ticketflow-api` aux access tokens. Vérifie la présence
   de `sub`, `exp`, `aud`, `scope` et `azp=notification-service`.
4. Fournis le secret uniquement au service Notification via son environnement.

Le scope n'est pas affecté à `ticketflow-web`. Customer vérifie à la fois le scope
et `azp`. Si le client porte un autre nom, configure
`ticketflow.customer.notification-client-id` en conséquence.
Le realm existant n'est pas remplacé et aucun secret de service n'est ajouté au dépôt.

## Tester et démontrer

Depuis la racine, avec un JDK 21 complet :

```sh
./mvnw -pl services/customer-service,services/booking-service,services/gateway-server -am verify
./mvnw verify
cd tests/contracts
npm ci
node --test contracts.test.cjs controller-responses.test.cjs
```

Les tests Java vérifient les contrôles d'accès, les préférences, la fermeture et
les courses entre écritures. Les scripts de migration sont testés sur H2 dans les
modes PostgreSQL et MySQL, à partir d'un schéma vide et d'un schéma existant ; cela
ne remplace pas une validation sur les deux moteurs réels. Les tests Node comparent
les réponses JSON réelles des contrôleurs aux schémas OpenAPI.

Le fichier [requests/tf009.http](requests/tf009.http) fournit un parcours manuel
pour IntelliJ ou un client HTTP compatible. Renseigne des access tokens de ton realm :
CLIENT avec audience `ticketflow-api`, et `customer:self` pour les appels internes.
Le jeton de Notification est distinct. Démonstration attendue : création, modification,
préférences, éligibilité autorisée, fermeture, éligibilité refusée, puis 409 sur modification.

Déploie Customer avant la version de Booking qui utilise `/me/eligibility`.
Sans cette route disponible, Booking refuse la création au lieu de considérer
le profil comme éligible.

Validation de cette livraison : 44 tests Java et 8 tests de contrats passent.
Le service a aussi démarré avec le profil `local-postgres` sur PostgreSQL 17.12,
avec migrations et validation Hibernate ; 14 tests Customer REST, confidentialité
et concurrence ont été rejoués sur ce moteur. MySQL reste à vérifier sur une
instance réelle ; ses scripts passent les tests de compatibilité H2.
