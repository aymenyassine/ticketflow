# Customer Service — TF-009

Customer utilise la base `customer_service` du MySQL 8.4 de TicketFlow. Le sujet
`sub` du JWT Keycloak détermine le profil des routes personnelles.

| Méthode | Route | Résultat |
| --- | --- | --- |
| POST | `/api/v1/customers/me` | Crée le profil du client authentifié |
| GET | `/api/v1/customers/me` | Lit son profil et le statut du compte |
| PATCH / PUT | `/api/v1/customers/me` | Modifie le profil. PATCH accepte une mise à jour partielle et le nom d'affichage |
| GET / PATCH / PUT | `/api/v1/customers/me/preferences` | Lit ou modifie la langue et les préférences de notification |
| DELETE | `/api/v1/customers/me` | Demande la fermeture avec un jeton CLIENT portant `customer:self` |
| GET | `/internal/v1/customers/me/eligibility` | Indique à Booking si le client peut réserver |
| GET | `/internal/v1/customers/{id}/notification-recipient` | Retourne le destinataire autorisé à Notification |

Préfixer les chemins publics par `/customer-service` via Gateway. Les routes
`/internal` sont réservées aux appels directs. Les routes historiques par
identifiant restent réservées à ADMIN.

## Démarrer avec MySQL

Depuis la racine, lancer le Compose existant, qui conserve le port hôte 3307,
le volume et le script d'initialisation.

```sh
docker compose -f infra/docker-compose.yml up -d --wait mysql
./mvnw -pl security-common -am install -DskipTests
```

Fournir `CUSTOMER_DB_PASSWORD` au processus Java avec le mot de passe du compte
MySQL configuré localement. L'URL par défaut est
`jdbc:mysql://localhost:3307/customer_service` et le compte par défaut
`ticketflow`. Adapter avec `CUSTOMER_DB_URL` et `CUSTOMER_DB_USERNAME` au besoin.
Config Server peut fournir ces paramètres pour un déploiement partagé. Son
fichier Customer doit conserver MySQL et `spring.jpa.hibernate.ddl-auto=validate`.

```sh
./mvnw -pl services/customer-service spring-boot:run
```

Démarrer aussi Keycloak, Eureka et Booking pour le parcours complet. Pour une
instance Booking directe, configurer `TICKETFLOW_CUSTOMER_BOOKING_URL`.

Flyway exécute V1 à V3 sur une base vide. Pour un ancien schéma Customer créé
sans Flyway, sauvegarder la base et vérifier qu'il correspond à V1, puis utiliser
`CUSTOMER_DB_BASELINE_ON_MIGRATE=true` pour le premier démarrage. Flyway enregistre
V1 comme référence et applique V2 puis V3. Remettre ensuite la variable à sa
valeur par défaut. Une base avec un historique Flyway applique les versions
manquantes normalement.

## Préférences et fermeture

PATCH accepte les champs fournis. Par exemple,
`{"channels":{"EMAIL":false,"TELEGRAM":true,"IN_APP":true}}` modifie les trois canaux.
Le réglage initial autorise EMAIL. TELEGRAM nécessite également une liaison
issue du parcours de vérification de TF-030. L'option de canal ne crée pas
cette liaison. Le canal EMAIL respecte aussi les consentements distincts pour
les messages transactionnels et informatifs.

Notification doit consulter le destinataire à chaque envoi avec son jeton
de service `azp=notification-service`, son scope `customer:notify` et l'audience
`ticketflow-api`. La requête précise `purpose=TRANSACTIONAL` ou
`purpose=INFORMATIONAL` et peut sélectionner `channel` (EMAIL par défaut).

La rétention est de 30 jours (`P30D`) à compter de la fermeture. La variable
`CUSTOMER_RETENTION` permet de définir une autre durée positive au format ISO 8601.
Une valeur explicitement vide ou un service Booking indisponible entraîne un
HTTP 503 à la fermeture. Une réservation encore `PENDING` entraîne un HTTP 409. Après
fermeture, les nouvelles réservations sont refusées et l'historique reste
accessible. Le contrôle Booking observe les réservations déjà enregistrées.
Une création et une fermeture simultanées nécessitent une coordination
supplémentaire entre les deux services.

Customer enregistre `CustomerClosed` dans l'audit local dans la même
transaction que la fermeture. Après le délai de rétention, la tâche planifiée
efface les coordonnées, la liaison de canal et le nom d'affichage, remplace
les noms par un libellé neutre et inscrit `CustomerAnonymized`. Elle conserve
l'identifiant et la liaison OIDC pour l'historique. Aucun événement n'est émis
sur Kafka à ce stade.

## Vérification

```sh
./mvnw verify
cd tests/contracts
npm ci
node --test contracts.test.cjs controller-responses.test.cjs
```

Le test local `tester_tf009.py` se lance depuis le dossier qui contient les
scripts Python TicketFlow. Démarrer Gateway, Customer, Booking et Keycloak,
puis utiliser un compte CLIENT de démo avec un profil actif.

```sh
python3 tester_tf009.py
```

Le script lit les réservations existantes. Après confirmation, il vérifie
que l'API répond 409 avec une réservation en attente ou 204 sans réservation
en attente, puis relit le statut du profil.

Pour créer puis annuler une réservation pendant le test, démarrer aussi Event
et lancer `python3 tester_tf009.py UUID_EVENEMENT_DE_DEMO` avec un compte CLIENT
de démo sans profil Customer. Utiliser un événement publié à venir avec une
place disponible. Les tests Customer vérifient le délai de rétention.

Le scénario [requests/tf009.http](requests/tf009.http) permet de rejouer les
appels Customer individuellement.
