#!/usr/bin/env bash
# End-to-end test of the packaged simulator and gateway with a real Mosquitto, using password and
# TLS: outages of the broker and of the plant, sudden death and restart. Takes about two minutes.
# Build first with scripts/mvn.sh package. Everything it starts is on free ports of 127.0.0.1, and
# is stopped at the end.
set -euo pipefail

MOSQUITTO="eclipse-mosquitto:2.0.23"
ROOT="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd -P)"
ID="industrial-lab-e2e-$$"
SITE="e2e"
WORK="$(mktemp -d)"
BUFFER="data/$ID" # inside data/gateway of the project

fail() {
  echo "FAILED: $*" >&2
  echo "--- end of the gateway log" >&2
  grep -v "^\s*at " "$WORK/gateway.log" | tail -n 15 >&2 || true
  echo "--- end of the broker log" >&2
  docker logs --tail 15 "$ID-broker" >&2 || true
  exit 1
}
step() { echo "[$(date +%H:%M:%S)] $*"; }

for name in industrial-lab-simulator industrial-lab-gateway; do
  if docker container inspect "$name" >/dev/null 2>&1; then
    rm -rf "$WORK"
    echo "$name is already running; stop it first" >&2
    exit 1
  fi
done

STARTED=()
cleanup() {
  local name
  for name in "${STARTED[@]}"; do
    # With --volumes, or the anonymous ones that the Mosquitto image declares would stay.
    docker rm --force --volumes "$name" >/dev/null 2>&1 || true
  done
  wait 2>/dev/null || true
  rm -rf "$WORK" "${ROOT:?}/data/gateway/$ID"
}
trap cleanup EXIT

# Below 32768, where Linux takes the ports of outgoing connections: one of those could take the
# port of a server while it is stopped.
read -r HTTP_SIM OPCUA MODBUS HTTP_GW MQTT MQTTS < <(python3 - <<'PY'
import random, socket
ports = []
for port in random.sample(range(20000, 30000), 1000):
    with socket.socket() as s:
        try:
            s.bind(("127.0.0.1", port))
        except OSError:
            continue
    ports.append(port)
    if len(ports) == 6:
        break
print(*ports)
PY
)

# --- Broker, with a password and a certificate made for this run
export GATEWAY_MQTT_USERNAME="e2e-user"
GATEWAY_MQTT_PASSWORD="$(openssl rand -hex 16)"
export GATEWAY_MQTT_PASSWORD
export GATEWAY_MQTT_TLS_ENABLED=true
export GATEWAY_MQTT_TLS_CAFILE="$WORK/ca.pem"

mkdir "$WORK/broker" "$WORK/broker/data"
(
  cd "$WORK"
  openssl req -x509 -newkey rsa:2048 -nodes -days 2 -subj "/CN=e2e test CA" \
    -keyout ca.key -out ca.pem
  openssl req -newkey rsa:2048 -nodes -subj "/CN=e2e broker" \
    -keyout broker/server.key -out server.csr
  openssl x509 -req -in server.csr -CA ca.pem -CAkey ca.key -CAcreateserial -days 2 \
    -extfile <(echo "subjectAltName=IP:127.0.0.1") -out broker/server.pem
) 2>"$WORK/openssl.log" || fail "openssl: $(tail -n 3 "$WORK/openssl.log")"
cat >"$WORK/broker/mosquitto.conf" <<CONF
allow_anonymous false
password_file /mosquitto/config/passwords
persistence true
persistence_location /mosquitto/config/data/
max_queued_messages 0
listener 1883
listener 8883
certfile /mosquitto/config/server.pem
keyfile /mosquitto/config/server.key
CONF
as_me=(--user "$(id -u):$(id -g)" -v "$WORK/broker:/mosquitto/config")
docker run --rm "${as_me[@]}" "$MOSQUITTO" \
  mosquitto_passwd -b -c /mosquitto/config/passwords \
  "$GATEWAY_MQTT_USERNAME" "$GATEWAY_MQTT_PASSWORD" 2>/dev/null
STARTED+=("$ID-broker")
docker run --detach --name "$ID-broker" "${as_me[@]}" --memory 64m \
  -p "127.0.0.1:$MQTT:1883" -p "127.0.0.1:$MQTTS:8883" "$MOSQUITTO" >/dev/null

# --- Consumer with a persistent session: the broker keeps for it what it misses
consume() {
  docker run --rm --init --name "$ID-consumer" --network host "$MOSQUITTO" \
    mosquitto_sub -h 127.0.0.1 -p "$MQTT" -u "$GATEWAY_MQTT_USERNAME" -P "$GATEWAY_MQTT_PASSWORD" \
    -i "$ID-consumer" -c -q 1 -t "lab/$SITE/#" -F '%r %t %p' >>"$WORK/messages.txt" 2>/dev/null
}
gateway() {
  "$ROOT/scripts/run-gateway.sh" --server.port="$HTTP_GW" --gateway.site="$SITE" \
    --gateway.opcua.endpoint="opc.tcp://127.0.0.1:$OPCUA" --gateway.mqtt.port="$MQTTS" \
    --gateway.opcua.sampling-interval=200ms --gateway.reconnect.max-delay=2s \
    --gateway.buffer.directory="$BUFFER" --logging.level.dev.industriallab=DEBUG \
    >>"$WORK/gateway.log" 2>&1
}

status() { curl -sf --max-time 3 "http://127.0.0.1:$HTTP_GW/api/status"; }
field() { status | jq -r "$1"; }
wait_for() { # description, seconds, command
  local what="$1" end=$((SECONDS + $2))
  shift 2
  until "$@" >/dev/null 2>&1; do
    ((SECONDS < end)) || fail "timeout waiting for: $what"
    sleep 0.2
  done
}
status_is() { status | jq -e "$1"; }
received() { grep -qE "$1" "$WORK/messages.txt"; }
last_status_is() { grep " lab/$SITE/\$status " "$WORK/messages.txt" | tail -n 1 | grep -q "$1"; }
fault() {
  curl -sf -X POST "http://127.0.0.1:$HTTP_SIM/api/faults" \
    -H 'Content-Type: application/json' -d "$1" >/dev/null
}
clear_faults() { curl -sf -X DELETE "http://127.0.0.1:$HTTP_SIM/api/faults"; }
both_up='.links.OPCUA.status == "UP" and .links.MQTT.status == "UP"'

touch "$WORK/messages.txt"
STARTED+=("$ID-consumer")
consume &
wait_for "the consumer" 20 sh -c "docker logs $ID-broker 2>&1 | grep -q 'as $ID-consumer'"

step "Gateway alone: the API answers without the plant"
STARTED+=(industrial-lab-gateway)
gateway &
wait_for "the gateway to report the missing plant" 20 \
  status_is '.links.OPCUA.status == "DOWN" and .links.MQTT.status == "UP" and .lastError != null'

step "Simulator started"
STARTED+=(industrial-lab-simulator)
"$ROOT/scripts/run-simulator.sh" --server.port="$HTTP_SIM" --simulator.opcua.port="$OPCUA" \
  --simulator.modbus.port="$MODBUS" >"$WORK/simulator.log" 2>&1 &
wait_for "the 12 tags with good quality" 60 \
  status_is "$both_up and ([.tags[] | select(.quality == \"GOOD\")] | length) == 12"

step "Bad quality reaches the consumer"
fault '{"type":"BAD_QUALITY","target":"PumpStation1.Pressure"}'
wait_for "a BAD message" 20 \
  sh -c "grep PumpStation1/Pressure '$WORK/messages.txt' | tail -n 1 | grep -q '\"value\":null,\"quality\":\"BAD\"'"
clear_faults

for outage in 1 2; do
  step "Broker stopped, outage $outage"
  docker stop "$ID-broker" >/dev/null
  wait_for "messages in the buffer" 60 status_is '.links.MQTT.status == "DOWN" and .messages.buffered > 100'
  step "  $(field .messages.buffered) messages in the buffer; broker started"
  docker start "$ID-broker" >/dev/null
  wait_for "the buffer to be sent" 60 status_is '.links.MQTT.status == "UP" and .messages.buffered < 20'
done

step "Plant cut for 3 seconds"
fault '{"type":"CONNECTION_DROP","target":"OPCUA","durationSeconds":3}'
wait_for "the warning to consumers" 20 last_status_is '"opcua":"DOWN"'
wait_for "the recovery" 40 last_status_is '"opcua":"UP"'

step "Broker stopped, and gateway killed with messages in the buffer"
docker stop "$ID-broker" >/dev/null
wait_for "messages in the buffer" 60 status_is '.links.MQTT.status == "DOWN" and .messages.buffered > 100'
published="$(field .messages.published)"
docker kill industrial-lab-gateway >/dev/null
wait_for "the container to disappear" 20 \
  sh -c '! docker container inspect industrial-lab-gateway'
gateway &
wait_for "the gateway to recover the buffer" 60 status_is '.links.OPCUA.status == "UP" and .messages.buffered > 100'
docker start "$ID-broker" >/dev/null
wait_for "the buffer to be sent" 60 status_is '.links.MQTT.status == "UP" and .messages.buffered < 20'

step "Comparing what the gateway counts with what the consumer has"
fault '{"type":"CONNECTION_DROP","target":"OPCUA"}'
wait_for "everything to be sent" 40 \
  status_is '.links.OPCUA.status == "DOWN" and .messages.buffered == 0 and all(.tags[]; .quality == "BAD")'
[[ "$(field .messages.discarded)" == 0 ]] || fail "messages discarded"
published=$((published + $(field .messages.published)))
cat >"$WORK/check.py" <<'PY'
import json, sys

expected, site = int(sys.argv[2]), sys.argv[3]
seen, last, repeated, disorder = set(), {}, 0, 0
for line in open(sys.argv[1], encoding="utf-8"):
    retained, topic, payload = line.rstrip("\n").split(" ", 2)
    # The retained ones are sent again every time the consumer comes back.
    if retained == "1" or topic == f"lab/{site}/$status":
        continue
    body = json.loads(payload)
    assert list(body) == ["value", "quality", "sourceTimestamp", "unit"], payload
    key = (topic, payload)
    if key in seen:
        repeated += 1
        continue
    seen.add(key)
    # Pads the fraction, whose length varies, to compare as text.
    moment, _, fraction = body["sourceTimestamp"].rstrip("Z").partition(".")
    moment = (moment, fraction.ljust(9, "0"))
    disorder += moment < last.get(topic, ("", ""))
    last[topic] = moment
if len(seen) < expected:
    sys.exit(1)
print(f"  {expected} published, {len(seen)} different received, {repeated} repeated, "
      f"{disorder} out of order, {len(last)} tags")
sys.exit(0 if len(seen) == expected and disorder == 0 and len(last) == 12 else 2)
PY
check() { python3 "$WORK/check.py" "$WORK/messages.txt" "$published" "$SITE"; }
wait_for "the consumer to have everything" 30 check
check || fail "what was received does not match"

step "Gateway killed with the broker up: Last Will"
clear_faults
wait_for "the recovery" 40 last_status_is '"opcua":"UP"'
docker kill industrial-lab-gateway >/dev/null
wait_for "the Last Will" 30 last_status_is '"state":"OFFLINE","opcua":"UNKNOWN","timestamp":null'

step "Orderly stop"
wait_for "the container to disappear" 20 sh -c '! docker container inspect industrial-lab-gateway'
gateway &
wait_for "the gateway" 60 status_is "$both_up"
body="$(status)"
docker stop industrial-lab-gateway >/dev/null
wait_for "the farewell" 20 last_status_is '"state":"OFFLINE","opcua":"UNKNOWN","timestamp":"'

grep -q DEBUG "$WORK/gateway.log" || fail "the log was expected to be detailed"
for secret in "$GATEWAY_MQTT_PASSWORD" "$GATEWAY_MQTT_USERNAME"; do
  if grep -qF "$secret" "$WORK/gateway.log" || grep -qF "$secret" <<<"$body"; then
    fail "a credential is shown in the log or in the API"
  fi
done
step "PASSED"
