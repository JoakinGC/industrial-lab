#!/usr/bin/env bash
# End-to-end test of the packaged simulator and alarm engine: a tripped pump, bad quality, a lost
# connection, sudden death with open alarms and a flood. A local server plays the webhook and
# Telegram: nothing leaves this machine. Takes about two and a half minutes.
# Build first with scripts/mvn.sh package. Everything it starts is on free ports of 127.0.0.1, and
# is stopped at the end.
#
# alarms() passes on options that no call needs today.
# shellcheck disable=SC2119,SC2120
set -euo pipefail

ROOT="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd -P)"
ID="industrial-lab-e2e-$$"
WORK="$(mktemp -d)"
DATA="$ROOT/data/alarms/$ID"

fail() {
  echo "FAILED: $*" >&2
  echo "--- open alarms" >&2
  api alarms | jq -c '.[] | {id, ruleId, state, live}' >&2 || true
  echo "--- end of the log of the alarms" >&2
  grep -v "^\s*at " "$WORK/alarms.log" | tail -n 15 >&2 || true
  exit 1
}
step() { echo "[$(date +%H:%M:%S)] $*"; }

for name in industrial-lab-simulator industrial-lab-alarms; do
  if docker container inspect "$name" >/dev/null 2>&1; then
    rm -rf "$WORK"
    echo "$name is already running; stop it first" >&2
    exit 1
  fi
done

STARTED=()
FAKE=""
cleanup() {
  local name
  for name in "${STARTED[@]}"; do
    docker rm --force --volumes "$name" >/dev/null 2>&1 || true
  done
  if [[ -n "$FAKE" ]]; then kill "$FAKE" 2>/dev/null || true; fi
  wait 2>/dev/null || true
  rm -rf "$WORK" "${DATA:?}"
}
trap cleanup EXIT

# Below 32768, where Linux takes the ports of outgoing connections: one of those could take the
# port of a server while it is stopped.
read -r HTTP_SIM OPCUA MODBUS HTTP_ALARMS HTTP_FAKE < <(python3 - <<'PY'
import random, socket
ports = []
for port in random.sample(range(20000, 30000), 1000):
    with socket.socket() as s:
        try:
            s.bind(("127.0.0.1", port))
        except OSError:
            continue
    ports.append(port)
    if len(ports) == 5:
        break
print(*ports)
PY
)

# --- Webhook and Telegram, which note down what they get and answer what the files say
cat >"$WORK/fake.py" <<'PY'
import http.server, json, pathlib, sys

work = pathlib.Path(sys.argv[2])

class Handler(http.server.BaseHTTPRequestHandler):
    def do_POST(self):
        body = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
        kind = "telegram" if self.path.startswith("/bot") else "webhook"
        status = int((work / f"{kind}.status").read_text())
        with open(work / f"{kind}.jsonl", "a") as file:
            print(json.dumps({"path": self.path, "status": status, "body": body}), file=file)
        answer = json.dumps({"ok": status == 200}).encode()
        self.send_response(status)
        self.send_header("Content-Length", str(len(answer)))
        self.end_headers()
        self.wfile.write(answer)

    def log_message(self, *args):
        pass

http.server.ThreadingHTTPServer(("127.0.0.1", int(sys.argv[1])), Handler).serve_forever()
PY
touch "$WORK/webhook.jsonl" "$WORK/telegram.jsonl"
echo 200 >"$WORK/webhook.status"
echo 200 >"$WORK/telegram.status"
python3 "$WORK/fake.py" "$HTTP_FAKE" "$WORK" &
FAKE=$!

HOOK="/hook-$(openssl rand -hex 16)"
export ALARMS_WEBHOOK_URL="http://127.0.0.1:$HTTP_FAKE$HOOK"
ALARMS_WEBHOOK_TOKEN="$(openssl rand -hex 16)"
ALARMS_TELEGRAM_TOKEN="123456:$(openssl rand -hex 16)"
export ALARMS_WEBHOOK_TOKEN ALARMS_TELEGRAM_TOKEN
export ALARMS_TELEGRAM_CHAT_ID="-100123454321"

alarms() {
  "$ROOT/scripts/run-alarms.sh" --server.port="$HTTP_ALARMS" \
    --alarms.database="data/$ID/alarms.db" \
    --alarms.opcua.endpoint="opc.tcp://127.0.0.1:$OPCUA" --alarms.reconnect.max-delay=1s \
    --alarms.notices.retry.min-delay=1s --alarms.notices.retry.max-delay=2s \
    --alarms.notices.telegram.api-url="http://127.0.0.1:$HTTP_FAKE" \
    --logging.level.dev.industriallab=DEBUG "$@" >>"$WORK/alarms.log" 2>&1
}

api() { curl -sf --max-time 3 "http://127.0.0.1:$HTTP_ALARMS/api/$1"; }
post() { # path, body
  curl -sf --max-time 3 -X POST "http://127.0.0.1:$HTTP_ALARMS/api/$1" \
    -H 'Content-Type: application/json' -d "$2"
}
wait_for() { # description, seconds, command
  local what="$1" end=$((SECONDS + $2))
  shift 2
  until "$@" >/dev/null 2>&1; do
    ((SECONDS < end)) || fail "timeout waiting for: $what"
    sleep 0.2
  done
}
is() { api "$1" | jq -e "$2"; }
state_is() { is alarms "any(.[]; .ruleId == \"$1\" and .state == \"$2\")"; }
id_of() { api alarms | jq ".[] | select(.ruleId == \"$1\") | .id"; }
acknowledge() { post "alarms/$(id_of "$1")/acknowledge" "{\"by\":\"$2\",\"comment\":\"e2e\"}" >/dev/null; }
# How many times the webhook accepted something about a rule.
accepted() {
  jq -s "[.[] | select(.status == 200 and .body.alarm.ruleId == \"$1\")] | length" "$WORK/webhook.jsonl"
}
accepted_is() { [[ "$(accepted "$1")" == "$2" ]]; }
simulator() { # method, path, body
  curl -sf --max-time 3 -X "$1" "http://127.0.0.1:$HTTP_SIM/api/$2" \
    -H 'Content-Type: application/json' ${3:+-d "$3"} >/dev/null
}
# The level the clients see stays between 96 and 98, above both thresholds.
high_level='{"type":"ALARM_FLOOD","target":"PumpStation1.Tank.Level","parameters":{"threshold":97,"amplitude":1}}'
connected='.links.OPCUA.status == "UP" and all(.tags[]; .quality == "GOOD")'

step "Simulator and alarms started, with the default rules"
STARTED+=(industrial-lab-simulator)
"$ROOT/scripts/run-simulator.sh" --server.port="$HTTP_SIM" --simulator.opcua.port="$OPCUA" \
  --simulator.modbus.port="$MODBUS" >"$WORK/simulator.log" 2>&1 &
STARTED+=(industrial-lab-alarms)
alarms &
wait_for "the 12 tags with good quality" 60 is status "$connected and (.tags | length) == 12"
is alarms 'length == 0' >/dev/null || fail "a normal plant has alarms"

step "PUMP_TRIP: pump ordered but stopped"
simulator POST faults '{"type":"PUMP_TRIP","target":"PumpStation1.Pump1"}'
simulator POST tags/PumpStation1.Pump1.Command '{"value":true}'
wait_for "the alarm of the pump" 20 state_is pump1-not-running ACTIVE_UNACKED
is alarms 'length == 1' >/dev/null || fail "only the pump should have an alarm"
wait_for "the webhook" 10 accepted_is pump1-not-running 1
wait_for "Telegram" 10 grep -q "Bomba 1 ordenada pero parada" "$WORK/telegram.jsonl"
status="$(curl -s -o /dev/null -w '%{http_code}' -d by=intruder \
  "http://127.0.0.1:$HTTP_ALARMS/api/alarms/$(id_of pump1-not-running)/acknowledge")"
[[ "$status" == 415 ]] || fail "a form was answered $status"
acknowledge pump1-not-running Ana
wait_for "the acknowledgement" 5 state_is pump1-not-running ACTIVE_ACKED
simulator DELETE faults
wait_for "the alarm to close" 20 is history \
  '.items[0] | .ruleId == "pump1-not-running" and .state == "CLOSED" and .acknowledgedBy == "Ana"'

step "BAD_QUALITY: it does not end the alarms of the level"
simulator POST faults "$high_level"
wait_for "the first alarm of the level" 20 state_is tank-level-very-high ACTIVE_UNACKED
wait_for "the second one" 20 state_is tank-level-high ACTIVE_UNACKED
simulator POST faults '{"type":"BAD_QUALITY","target":"PumpStation1.Tank.Level"}'
wait_for "the alarm of quality" 20 state_is tank-level-bad ACTIVE_UNACKED
is alarms 'length == 3 and all(.[]; .state == "ACTIVE_UNACKED")
  and all(.[] | select(.type == "HIGH"); .live.condition == "UNKNOWN")' >/dev/null ||
  fail "the alarms of the level should be active, without a reliable value"

step "CONNECTION_DROP: one alarm for everything"
simulator POST faults '{"type":"CONNECTION_DROP","target":"OPCUA"}'
wait_for "the alarm of communication" 30 state_is no-communication ACTIVE_UNACKED
is alarms 'length == 4' >/dev/null || fail "one more alarm was expected"
simulator DELETE faults
wait_for "everything to be normal" 40 is alarms \
  'length == 4 and all(.[]; .state == "NORMAL_UNACKED")'
for rule in no-communication tank-level-bad tank-level-high tank-level-very-high; do
  acknowledge "$rule" Luis
done
is alarms 'length == 0' >/dev/null || fail "everything was acknowledged"

step "Killed with open alarms and a notice not delivered"
simulator POST faults "$high_level"
wait_for "the alarms of the level" 20 state_is tank-level-high ACTIVE_UNACKED
acknowledge tank-level-very-high Ana
wait_for "their notices" 10 is 'notices?status=PENDING&status=HELD' '.total == 0'
echo 503 >"$WORK/webhook.status"
simulator POST faults '{"type":"BAD_QUALITY","target":"PumpStation1.Pressure"}'
wait_for "a third alarm" 30 state_is pressure-bad ACTIVE_UNACKED
wait_for "its failed notice" 10 is 'notices?channel=WEBHOOK&status=PENDING' \
  '.total == 1 and .items[0].attempts > 0'
essence='[.[] | del(.live)] | sort_by(.id)'
before="$(api alarms | jq -c "$essence")"
total="$(api history | jq .total)"
docker kill industrial-lab-alarms >/dev/null
wait_for "the container to disappear" 20 sh -c '! docker container inspect industrial-lab-alarms'
seen_webhook="$(jq -s '[.[] | select(.status == 200)] | length' "$WORK/webhook.jsonl")"
seen_telegram="$(wc -l <"$WORK/telegram.jsonl")"
echo 200 >"$WORK/webhook.status"
alarms &
wait_for "the rules to be judged again" 60 is alarms \
  'length == 3 and all(.[]; .live.condition == "MET")'
wait_for "the notice that was missing" 20 accepted_is pressure-bad 1
sleep 3 # to give a chance to what must not happen
[[ "$(api alarms | jq -c "$essence")" == "$before" ]] || fail "the alarms are not the same"
is history ".total == $total" >/dev/null || fail "there are new alarms after the restart"
now="$(jq -s '[.[] | select(.status == 200)] | length' "$WORK/webhook.jsonl")"
[[ "$now" == $((seen_webhook + 1)) ]] || fail "the webhook got $now, and had $seen_webhook"
[[ "$(wc -l <"$WORK/telegram.jsonl")" == "$seen_telegram" ]] || fail "Telegram got repeated notices"
simulator DELETE faults
wait_for "the acknowledged one to close and the others to wait" 30 is alarms \
  'length == 2 and all(.[]; .state == "NORMAL_UNACKED")'
acknowledge tank-level-high Ana
acknowledge pressure-bad Ana

step "ALARM_FLOOD: the delays of the default rules absorb it"
simulator POST faults '{"type":"ALARM_FLOOD","target":"*"}'
sleep 8
is alarms 'length == 0' >/dev/null || fail "the oscillation raised alarms"
simulator DELETE faults

step "ALARM_FLOOD: 80 rules without delays"
docker stop industrial-lab-alarms >/dev/null
wait_for "the container to disappear" 20 sh -c '! docker container inspect industrial-lab-alarms'
{
  printf 'alarms:\n  notices:\n    group: { window: 5s }\n  rules:\n'
  tags=(Tank.Level:90 Tank.Temperature:30 Inflow:100 Outflow:150 Pressure:4 Pump1.Current:12 Pump2.Current:12)
  for i in $(seq 80); do
    tag="${tags[i % 7]}"
    priority=MEDIUM
    ((i == 80)) && priority=CRITICAL
    printf '    - { id: flood-%d, type: HIGH, tag: PumpStation1.%s, threshold: %s, priority: %s, message: Avalancha %d }\n' \
      "$i" "${tag%:*}" "${tag#*:}" "$priority" "$i"
  done
} >"$WORK/flood.yml"
ALARMS_CONFIG="$WORK/flood.yml" alarms &
wait_for "the tags" 60 is status "$connected"
webhook_before="$(wc -l <"$WORK/webhook.jsonl")"
simulator POST faults '{"type":"ALARM_FLOOD","target":"*"}'
wait_for "the 80 alarms" 20 is alarms 'length == 80'
wait_for "the critical one on its own" 3 accepted_is flood-80 1
flood() { tail -n "+$((webhook_before + 1))" "$WORK/webhook.jsonl"; }
summarized() { flood | jq -se '[.[] | select(.body.kind == "SUMMARY") | .body.summary.total] | add == 74'; }
wait_for "the summary" 20 summarized
# The temperature, read once a second, misses part of the oscillation: about 2 times in 7 seconds.
wait_for "the oscillation to go on" 60 is alarms \
  'all(.[]; .occurrences >= 3) and ([.[].occurrences] | add) >= 1000'
seconds='sub("\\.[0-9]+Z$"; "Z") | fromdateiso8601'
lag="$(api status | jq "(.timestamp | $seconds) -
  (.tags[] | select(.tag == \"PumpStation1.Tank.Level\") | .sourceTimestamp | $seconds)")"
((lag <= 3)) || fail "the engine is $lag seconds behind the plant"
is alarms 'length == 80' >/dev/null || fail "there should be one alarm for each rule"
sent="$(flood | wc -l)"
((sent <= 5 + 1 + 2)) || fail "$sent notices for one flood"
echo "  80 alarms, $(api alarms | jq '[.[].occurrences] | add') occurrences, $sent notices, $lag s behind"

step "Secrets"
grep -q DEBUG "$WORK/alarms.log" || fail "the log was expected to be detailed"
{
  cat "$WORK/alarms.log" "$DATA"/alarms.db*
  for path in status alarms history rules silences 'notices?size=200'; do api "$path"; done
} >"$WORK/everything"
for secret in "$HOOK" "$ALARMS_WEBHOOK_TOKEN" "$ALARMS_TELEGRAM_TOKEN" "${ALARMS_TELEGRAM_TOKEN#*:}" "$ALARMS_TELEGRAM_CHAT_ID"; do
  if grep -qaF -- "$secret" "$WORK/everything"; then
    fail "a secret is shown in the log, the database or the API"
  fi
done
step "PASSED"
