#!/usr/bin/env bash
set -Eeuo pipefail
ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
ENV_FILE="${TICKETFLOW_ENV_FILE:-$ROOT_DIR/.env}"
COMPOSE_FILE="${TICKETFLOW_COMPOSE_FILE:-$ROOT_DIR/infra/docker-compose.tf032-demo.yml}"
PROJECT_NAME="${COMPOSE_PROJECT_NAME:-ticketflow-tf032-demo}"
EXPECTED_COMPOSE="$ROOT_DIR/infra/docker-compose.tf032-demo.yml"
[[ "${TICKETFLOW_DEMO_PROFILE:-demo}" == demo ]] || { echo "ERROR: demo profile required" >&2; exit 2; }
[[ -f "$ENV_FILE" ]] || { echo "ERROR: missing $ENV_FILE" >&2; exit 2; }
COMPOSE_FILE="$(cd "$(dirname "$COMPOSE_FILE")" && pwd)/$(basename "$COMPOSE_FILE")"
[[ "$COMPOSE_FILE" == "$EXPECTED_COMPOSE" ]] || { echo "ERROR: only the canonical TF-032 Compose file is allowed" >&2; exit 2; }
[[ "$PROJECT_NAME" == ticketflow-tf032-demo ]] || { echo "ERROR: only project ticketflow-tf032-demo is allowed" >&2; exit 2; }
command -v docker >/dev/null || { echo "ERROR: docker is required" >&2; exit 2; }
command -v timeout >/dev/null || { echo "ERROR: timeout is required (Git Bash/WSL)" >&2; exit 2; }
echo "[seed] waiting for local infrastructure"
export COMPOSE_PROJECT_NAME="$PROJECT_NAME"
read_env_value() {
  local key="$1" value
  value="$(awk -v key="$key" 'index($0, key "=")==1 {sub("^" key "=", ""); print; exit}' "$ENV_FILE")"
  if [[ -n "$value" ]]; then printf -v "$key" '%s' "$value"; export "$key"; fi
}
read_env_value MYSQL_ADDRESS
read_env_value KAFKA_BOOTSTRAP_SERVERS
read_env_value CUSTOMER_DB_URL
read_env_value SPRING_DATASOURCE_URL
read_env_value TF032_MYSQL_PASSWORD
[[ -z "${MYSQL_ADDRESS:-}" || "$MYSQL_ADDRESS" == 127.0.0.1:13307 ]] || { echo "ERROR: MYSQL_ADDRESS must target 127.0.0.1:13307" >&2; exit 2; }
[[ -z "${KAFKA_BOOTSTRAP_SERVERS:-}" || "$KAFKA_BOOTSTRAP_SERVERS" == 127.0.0.1:19092 ]] || { echo "ERROR: Kafka must target 127.0.0.1:19092" >&2; exit 2; }
[[ -z "${CUSTOMER_DB_URL:-}" || "$CUSTOMER_DB_URL" == jdbc:mysql://127.0.0.1:13307/* ]] || { echo "ERROR: customer DB URL must target port 13307" >&2; exit 2; }
[[ -z "${SPRING_DATASOURCE_URL:-}" || "$SPRING_DATASOURCE_URL" == jdbc:mysql://127.0.0.1:13307/* ]] || { echo "ERROR: datasource URL must target port 13307" >&2; exit 2; }
export MYSQL_ADDRESS=127.0.0.1:13307
export KAFKA_BOOTSTRAP_SERVERS=127.0.0.1:19092
export CUSTOMER_DB_URL=jdbc:mysql://127.0.0.1:13307/customer_service?createDatabaseIfNotExist=true\&useSSL=false\&allowPublicKeyRetrieval=true
export TICKETFLOW_BOOKING_TOKEN_URI=http://127.0.0.1:18180/realms/ticketflow/protocol/openid-connect/token
export CUSTOMER_DB_USERNAME=ticketflow
export CUSTOMER_DB_PASSWORD="${TF032_MYSQL_PASSWORD:-tf032-ticketflow-local}"
export SPRING_DATASOURCE_USERNAME=ticketflow
export SPRING_DATASOURCE_PASSWORD="$CUSTOMER_DB_PASSWORD"
docker compose --env-file "$ENV_FILE" -f "$COMPOSE_FILE" up -d --wait --wait-timeout 120 mysql kafka keycloak
echo "[seed] loading official deterministic fixtures"
run_loader() {
  local module="$1"
  echo "[seed] $module"
  (cd "$ROOT_DIR" && timeout --foreground 120s ./mvnw -q -pl "$module" spring-boot:run \
    -Dspring-boot.run.profiles=demo \
    -Dspring-boot.run.arguments="--demo.seed=true --demo.one-shot=true --spring.main.web-application-type=servlet --server.port=0 --spring.cloud.config.enabled=false --spring.cloud.discovery.enabled=false --eureka.client.enabled=false --spring.security.oauth2.resourceserver.jwt.jwk-set-uri=http://127.0.0.1:18180/realms/ticketflow/protocol/openid-connect/certs")
}
for module in customer-service event-service booking-service; do
  case "$module" in
    customer-service) export SPRING_DATASOURCE_URL="$CUSTOMER_DB_URL" ;;
    event-service) export SPRING_DATASOURCE_URL="jdbc:mysql://127.0.0.1:13307/event_service?createDatabaseIfNotExist=true&useSSL=false&allowPublicKeyRetrieval=true" ;;
    booking-service) export SPRING_DATASOURCE_URL="jdbc:mysql://127.0.0.1:13307/booking_service?createDatabaseIfNotExist=true&useSSL=false&allowPublicKeyRetrieval=true" ;;
  esac
  case "$module" in
    customer-service) run_loader services/customer-service ;;
    event-service) run_loader services/event-service ;;
    booking-service) run_loader services/booking-service ;;
  esac || exit 1
done
echo "[seed] complete: customers, events/tiers and bookings loaded idempotently"
