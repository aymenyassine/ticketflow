#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "$0")/../.."
compose=(docker compose -f infra/docker-compose.yml)
issuer=http://localhost:8180/realms/ticketflow
curl --fail --silent --show-error "$issuer/.well-known/openid-configuration" |
  python3 -c 'import json, sys; assert json.load(sys.stdin)["issuer"] == sys.argv[1]' "$issuer"

# A unique topic makes this check repeatable while other developers use Kafka.
topic="tf002-check-$(date +%s)-$$"
kafka() {
  "${compose[@]}" exec -T kafka "/opt/kafka/bin/kafka-$1.sh" "${@:2}" --bootstrap-server kafka:29092
}
kafka topics --create --topic "$topic" --partitions 1 --replication-factor 1
trap 'kafka topics --delete --topic "$topic" >/dev/null' EXIT
printf '%s\n' "$topic" | kafka console-producer --topic "$topic"
received=$(kafka console-consumer --topic "$topic" --from-beginning --max-messages 1 --timeout-ms 20000)
[[ "$received" == "$topic" ]]
echo "TicketFlow realm ready and Kafka message received."
