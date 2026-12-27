#!/usr/bin/env bash
set -euo pipefail

# TicketFlow TF-027 Operator Health & Telemetry Dashboard
# Checks service /actuator/health, Kafka consumer lag & DLQ topics, and ADMIN metrics/circuitbreakers.

cd "$(dirname "$0")/../.."
ADMIN_TOKEN="${TICKETFLOW_ADMIN_TOKEN:-}"
COMPOSE_FILE="${TICKETFLOW_COMPOSE_FILE:-infra/docker-compose.yml}"

services=(
  "api-gateway:8080"
  "customer-service:8081"
  "event-service:8082"
  "booking-service:8084"
  "payment-service:8085"
  "notification-service:8086"
  "ticket-service:8087"
)

echo "=== TicketFlow Service Health ==="
for entry in "${services[@]}"; do
  name="${entry%%:*}"
  port="${entry##*:}"
  status=$(curl -sS --max-time 2 "http://127.0.0.1:${port}/actuator/health" | python3 -c 'import json,sys; print(json.load(sys.stdin).get("status","DOWN"))' 2>/dev/null || echo "UNREACHABLE")
  printf "  %-22s %-12s (port %s)\n" "$name" "$status" "$port"
done

if [[ -n "$ADMIN_TOKEN" ]]; then
  echo ""
  echo "=== Resilience4J Circuit Breakers & DLQ Metrics (ADMIN) ==="
  for entry in "booking-service:8084" "payment-service:8085" "notification-service:8086" "ticket-service:8087"; do
    name="${entry%%:*}"
    port="${entry##*:}"
    cb=$(curl -sS --max-time 2 -H "Authorization: Bearer ${ADMIN_TOKEN}" "http://127.0.0.1:${port}/actuator/circuitbreakers" 2>/dev/null | python3 -c 'import json,sys; d=json.load(sys.stdin); print(", ".join(f"{k}={v.get(\"state\")}" for k,v in d.get("circuitBreakers",{}).items()) or "none")' 2>/dev/null || echo "unavailable")
    dlq=$(curl -sS --max-time 2 -H "Authorization: Bearer ${ADMIN_TOKEN}" "http://127.0.0.1:${port}/actuator/metrics/ticketflow.kafka.dlq" 2>/dev/null | python3 -c 'import json,sys; m=json.load(sys.stdin).get("measurements",[]); print(m[0]["value"] if m else 0)' 2>/dev/null || echo "0")
    printf "  %-22s circuits=[%s] dlq=%s\n" "$name" "$cb" "$dlq"
  done
else
  echo ""
  echo "(Set TICKETFLOW_ADMIN_TOKEN to query ADMIN-protected /actuator/metrics and /actuator/circuitbreakers)"
fi

if docker compose -f "$COMPOSE_FILE" ps kafka --status running >/dev/null 2>&1; then
  echo ""
  echo "=== Kafka Consumer Lag & DLQ Topics ==="
  docker compose -f "$COMPOSE_FILE" exec -T kafka /opt/kafka/bin/kafka-topics.sh --bootstrap-server kafka:29092 --list 2>/dev/null | grep -E 'dlq|retry' || echo "  No DLQ/retry topics created yet"
  for group in booking-service payment-service notification-service ticket-service; do
    echo "  Group: $group"
    docker compose -f "$COMPOSE_FILE" exec -T kafka /opt/kafka/bin/kafka-consumer-groups.sh --bootstrap-server kafka:29092 --describe --group "$group" 2>/dev/null | awk 'NR==1 || NF>=6 {print "    " $0}' || true
  done
fi
