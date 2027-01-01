#!/usr/bin/env bash
# Soak test of the whole laboratory with docker compose: several clients at once while containers,
# the broker and the plant fail, measuring memory, disk, lost messages and errors.
#
#   scripts/soak.sh [minutes]      # 10 by default
#
# It only says what happened in the time it ran. It uses its own compose project, ports and volumes,
# and removes them at the end. It needs docker and python3 (standard library only).
set -euo pipefail

MINUTES="${1:-10}"
if [[ ! "$MINUTES" =~ ^[0-9]+([.][0-9]+)?$ ]]; then
  echo "Usage: scripts/soak.sh [minutes]" >&2
  exit 2
fi

# shellcheck source=scripts/compose-test-lib.sh
. "$(dirname -- "${BASH_SOURCE[0]}")/compose-test-lib.sh"
lab_setup soak
CONSUMERS=3

fail() {
  echo "FAILED: $*" >&2
  compose ps --all >&2 || true
  compose logs --no-color --tail 40 2>/dev/null | grep -vE '\|\s+at ' | tail -n 40 >&2 || true
  exit 1
}

up() { # services, or none for all
  compose up --no-build --detach --wait --wait-timeout 180 "$@" >>"$WORK/up.log" 2>&1 ||
    { tail -n 30 "$WORK/up.log" >&2; fail "the laboratory did not start"; }
}

step "Building the images"
lab_build >"$WORK/up.log" 2>&1 || { tail -n 30 "$WORK/up.log" >&2; fail "the images do not build"; }
step "Starting the broker of project $PROJECT"
up broker

# Before the gateway: what the broker confirms from its first message on has to reach them.
step "$CONSUMERS MQTT consumers with persistent sessions"
for i in $(seq "$CONSUMERS"); do
  docker run --detach --init --name "$PROJECT-consumer-$i" --network host --memory 32m \
    --user 1883:1883 "$MOSQUITTO" \
    mosquitto_sub -h 127.0.0.1 -p "$MQTT_PORT" -i "$PROJECT-$i" -c -q 1 -t 'lab/demo/#' -F '%r %t %p' \
    >/dev/null
  docker logs --follow "$PROJECT-consumer-$i" >"$WORK/consumer-$i.txt" 2>/dev/null &
done
# The topic has a literal dollar, which soak.py takes as not a message of the gateway.
# shellcheck disable=SC2016
subscribed() {
  compose exec -T broker mosquitto_pub -h 127.0.0.1 -q 1 -t 'lab/demo/$probe' -m ready
  local i
  for i in $(seq "$CONSUMERS"); do grep -q 'probe ready' "$WORK/consumer-$i.txt" || return 1; done
}
wait_for "the consumers to be subscribed" 30 subscribed

step "Starting the three applications"
up
wait_for "everything connected" 60 all_connected

step "Running for $MINUTES minutes"
python3 "$ROOT/scripts/soak.py" --root "$ROOT" --project "$PROJECT" --work "$WORK" \
  --minutes "$MINUTES" --consumers "$CONSUMERS"
