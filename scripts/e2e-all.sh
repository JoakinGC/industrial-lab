#!/usr/bin/env bash
# End-to-end test of the whole laboratory with docker compose: one fault seen at once over MQTT and
# as an alarm, the broker cut and back, each container killed and started again, and the data kept
# when the containers are recreated. Takes about three minutes once the images are built.
#
# It uses its own compose project, ports and volumes, so the data of the demo is not touched, and
# removes them at the end, also if it fails. It needs docker, curl, jq and python3.
set -euo pipefail

# shellcheck source=scripts/compose-test-lib.sh
. "$(dirname -- "${BASH_SOURCE[0]}")/compose-test-lib.sh"
lab_setup e2e

fail() {
  echo "FAILED: $*" >&2
  echo "--- containers" >&2
  compose ps --all >&2 || true
  echo "--- gateway" >&2
  gateway_api | jq -c '{links, messages}' >&2 || true
  echo "--- open alarms" >&2
  alarms_api alarms | jq -c '.[] | {id, ruleId, state, live}' >&2 || true
  echo "--- end of the logs" >&2
  compose logs --no-color --tail 40 2>/dev/null | grep -vE '\|\s+at ' | tail -n 40 >&2 || true
  exit 1
}

alarm_is() { alarms_is alarms "any(.[]; .ruleId == \"$1\" and .state == \"$2\")"; }
alarm_id() { alarms_api alarms | jq ".[] | select(.ruleId == \"$1\") | .id"; }
# Messages the consumer got as they happened, not as the retained value it finds on connecting.
received() { grep -qE "^0 lab/demo/${1//.//} ${2:-}" "$WORK/messages.txt"; }
received_count() { grep -cE "^0 lab/demo/${1//.//} " "$WORK/messages.txt" || true; }
received_more_than() { [[ "$(received_count "$1")" -gt "$2" ]]; }
tag_is_bad='.quality == "BAD" and .value == null'
# The time of the bad sample the gateway has of a tag, which identifies its message.
bad_since() { # tag
  gateway_api | jq -er ".tags[] | select(.tag == \"$1\" and .quality == \"BAD\") | .sourceTimestamp"
}
received_bad() { received "$1" ".*\"quality\":\"BAD\",\"sourceTimestamp\":\"$2\""; }

step "Building the images"
lab_build >"$WORK/up.log" 2>&1 || { tail -n 30 "$WORK/up.log" >&2; fail "the images do not build"; }
step "Starting project $PROJECT"
compose up --no-build --detach --wait --wait-timeout 180 >"$WORK/up.log" 2>&1 ||
  { tail -n 30 "$WORK/up.log" >&2; fail "the laboratory did not start"; }
wait_for "everything connected" 60 all_connected

step "Ports on 127.0.0.1 only, no process as root, other web sites refused"
for service in "${SERVICES[@]}"; do
  container="$(compose ps --quiet "$service")"
  hosts="$(docker inspect --format \
    '{{range .NetworkSettings.Ports}}{{range .}}{{println .HostIp}}{{end}}{{end}}' "$container" |
    sed '/^$/d' | sort -u)"
  [[ "$hosts" == 127.0.0.1 ]] || fail "$service publishes on: $hosts"
  uid="$(compose exec -T "$service" id -u)"
  [[ "$uid" != 0 ]] || fail "$service runs as root"
done
code() { curl -s -o /dev/null -w '%{http_code}' --max-time 3 "$@"; }
for port in "$SIMULATOR_HTTP_PORT" "$ALARMS_HTTP_PORT" "$GATEWAY_HTTP_PORT"; do
  [[ "$(code "http://127.0.0.1:$port/")" == 200 ]] || fail "no web panel on port $port"
  [[ "$(code -H 'Host: evil.example' "http://127.0.0.1:$port/actuator/health")" == 403 ]] ||
    fail "port $port answers to another host name"
done
[[ "$(code -X POST "http://127.0.0.1:$SIMULATOR_HTTP_PORT/api/recordings/start")" == 415 ]] ||
  fail "a POST without JSON started a recording"
[[ "$(code -X POST -H 'Content-Type: application/json' -H 'Origin: http://evil.example' \
  "http://127.0.0.1:$SIMULATOR_HTTP_PORT/api/recordings/start")" == 403 ]] ||
  fail "another origin started a recording"

# A consumer with a persistent session: the broker keeps for it what it misses.
docker run --detach --init --name "$PROJECT-consumer" --network host --memory 32m \
  --user 1883:1883 "$MOSQUITTO" \
  mosquitto_sub -h 127.0.0.1 -p "$MQTT_PORT" -i "$PROJECT" -c -q 1 -t 'lab/demo/#' -F '%r %t %p' \
  >/dev/null
# Followed into a file, to be able to search it. It ends when the container is removed.
docker logs --follow "$PROJECT-consumer" >"$WORK/messages.txt" 2>/dev/null &
wait_for "the consumer" 20 received PumpStation1.Tank.Level

step "One fault, seen at once over MQTT and as an alarm: a pump that trips"
simulator POST tags/PumpStation1.AutoMode '{"value":false}' >/dev/null
simulator POST faults '{"type":"PUMP_TRIP","target":"PumpStation1.Pump1"}' >/dev/null
simulator POST tags/PumpStation1.Pump1.Command '{"value":true}' >/dev/null
wait_for "the alarm of the pump" 20 alarm_is pump1-not-running ACTIVE_UNACKED
retained_is PumpStation1.Pump1.Command '.value == true' >/dev/null || fail "MQTT: no order"
retained_is PumpStation1.Pump1.Running '.value == false' >/dev/null || fail "MQTT: pump running"
pump_alarm="$(alarm_id pump1-not-running)"
acknowledge "$pump_alarm" Ana
simulator DELETE faults
wait_for "the alarm to close" 20 alarms_is "alarms/$pump_alarm" '.alarm.state == "CLOSED"'
simulator POST tags/PumpStation1.AutoMode '{"value":true}' >/dev/null

step "And a sensor that goes bad"
simulator POST faults '{"type":"BAD_QUALITY","target":"PumpStation1.Tank.Level"}' >/dev/null
wait_for "the bad value on MQTT" 20 retained_is PumpStation1.Tank.Level "$tag_is_bad"
wait_for "the alarm of quality" 20 alarm_is tank-level-bad ACTIVE_UNACKED
retained_is PumpStation1.Tank.Level "$tag_is_bad" >/dev/null || fail "MQTT and alarm do not agree"
received PumpStation1.Tank.Level '.*"quality":"BAD"' || fail "the consumer did not get the bad value"
level_alarm="$(alarm_id tank-level-bad)"
simulator DELETE faults
wait_for "the good value again" 20 retained_is PumpStation1.Tank.Level '.quality == "GOOD"'

step "Broker cut: the alarms go on, the gateway keeps what it cannot send"
compose stop broker >/dev/null 2>&1
wait_for "messages in the buffer" 60 gateway_is '.links.MQTT.status == "DOWN" and .messages.buffered > 50'
# A fault that begins and ends during the cut: it can only reach the consumer through the buffer.
simulator POST faults '{"type":"BAD_QUALITY","target":"PumpStation1.Pressure"}' >/dev/null
wait_for "the bad pressure in the gateway" 20 bad_since PumpStation1.Pressure
during_cut="$(bad_since PumpStation1.Pressure)"
wait_for "an alarm during the cut" 30 alarm_is pressure-bad ACTIVE_UNACKED
simulator DELETE faults
wait_for "it to end" 30 alarm_is pressure-bad NORMAL_UNACKED
step "  $(gateway_api | jq .messages.buffered) messages in the buffer; broker started"
compose start broker >/dev/null 2>&1
wait_for "the buffer to be sent" 60 gateway_is '.links.MQTT.status == "UP" and .messages.buffered < 20'
wait_for "what happened during the cut" 30 received_bad PumpStation1.Pressure "$during_cut"
gateway_is '.messages.discarded == 0' >/dev/null || fail "messages discarded"

for service in simulator gateway alarms broker; do
  step "Container $service killed and started again"
  compose kill "$service" >/dev/null 2>&1
  if [[ "$service" == simulator ]]; then
    wait_for "the others to notice" 30 gateway_is '.links.OPCUA.status == "DOWN"'
    wait_for "the alarms to notice" 30 alarm_is no-communication ACTIVE_UNACKED
  fi
  compose up --detach --wait --wait-timeout 90 >/dev/null 2>&1 || fail "$service did not come back"
  wait_for "everything connected again" 60 all_connected
  count="$(received_count PumpStation1.Tank.Level)"
  wait_for "new data at the consumer" 30 received_more_than PumpStation1.Tank.Level "$count"
done
wait_for "the communication alarm to end" 30 alarm_is no-communication NORMAL_UNACKED

step "Containers removed and created again: the data is still there"
simulator POST recordings/start >/dev/null
wait_for "something recorded" 10 sh -c "curl -sf http://127.0.0.1:$SIMULATOR_HTTP_PORT/api/recordings |
  jq -e '.[0].durationMs >= 500'"
recording="$(simulator POST recordings/stop | jq -r .id)"
compose exec -T broker mosquitto_pub -h 127.0.0.1 -q 1 -r -t lab/marker -m kept
history_before="$(alarms_api history | jq .total)"
open_before="$(alarms_api alarms | jq -c '[.[].id] | sort')"
compose stop broker >/dev/null 2>&1
wait_for "the gateway to lose the broker" 30 gateway_is '.links.MQTT.status == "DOWN"'
simulator POST faults '{"type":"BAD_QUALITY","target":"PumpStation1.Tank.Temperature"}' >/dev/null
wait_for "the bad temperature in the gateway" 20 bad_since PumpStation1.Tank.Temperature
before_recreating="$(bad_since PumpStation1.Tank.Temperature)"
simulator DELETE faults
wait_for "the good temperature again" 20 gateway_is \
  'any(.tags[]; .tag == "PumpStation1.Tank.Temperature" and .quality == "GOOD")'
before="$(compose ps --all --quiet | sort)"
compose down --timeout 10 >/dev/null 2>&1
compose up --detach --wait --wait-timeout 120 >/dev/null 2>&1 || fail "it did not start again"
[[ -z "$(comm -12 <(echo "$before") <(compose ps --all --quiet | sort))" ]] ||
  fail "the containers were not recreated"
wait_for "everything connected" 60 all_connected
wait_for "the message buffered before recreating" 60 \
  received_bad PumpStation1.Tank.Temperature "$before_recreating"
[[ "$(compose exec -T broker mosquitto_sub -h 127.0.0.1 -t lab/marker -C 1 -W 3)" == kept ]] ||
  fail "the broker lost its retained messages"
alarms_is history ".total >= $history_before" >/dev/null || fail "alarms of the history lost"
alarms_is "alarms/$pump_alarm" '.alarm.state == "CLOSED" and .alarm.acknowledgedBy == "Ana"' >/dev/null ||
  fail "the closed alarm is not as it was"
alarms_is "alarms/$level_alarm" '.alarm.ruleId == "tank-level-bad"' >/dev/null || fail "alarm lost"
alarms_is alarms "([.[].id] | sort) == $open_before" >/dev/null || fail "open alarms changed"
simulator GET recordings | jq -e "any(.[]; .id == \"$recording\")" >/dev/null ||
  fail "the recording is gone"

step "Removing the test project"
lab_cleanup
trap - EXIT
free_of_leftovers || { echo "FAILED: something of $PROJECT is left" >&2; exit 1; }
step "PASSED"
