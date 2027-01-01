# Shared by e2e-all.sh and soak.sh, which source it: a laboratory of their own with docker compose,
# with its own project name, ports and volumes, so that the data of the demo is never touched, and
# removed at the end whatever happens.
# shellcheck shell=bash

# Used by the scripts that source this.
# shellcheck disable=SC2034
MOSQUITTO="eclipse-mosquitto:2.0.23"
# shellcheck disable=SC2034
SERVICES=(broker simulator gateway alarms)

step() { echo "[$(date +%H:%M:%S)] $*"; }

# lab_setup <name>: sets PROJECT, WORK and the ports, and removes all of it on exit.
lab_setup() {
  ROOT="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd -P)"
  PROJECT="industrial-lab-$1-$$"
  WORK="$(mktemp -d)"

  # Nothing from the environment of whoever runs this, nor from their .env (see compose()), reaches
  # the laboratory: in particular no real webhook, Telegram bot or broker.
  local name
  for name in $(compgen -e); do
    case "$name" in
      ALARMS_* | GATEWAY_* | SIMULATOR_* | COMPOSE_*) unset "$name" ;;
    esac
  done
  # shellcheck source=scripts/docker-env.sh
  . "$ROOT/scripts/docker-env.sh"

  # Below 32768, where Linux takes the ports of outgoing connections: one of those could take the
  # port of a server while it is stopped.
  read -r SIMULATOR_HTTP_PORT OPCUA_PORT MODBUS_PORT ALARMS_HTTP_PORT GATEWAY_HTTP_PORT MQTT_PORT \
    < <(python3 - <<'PY'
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
  export SIMULATOR_HTTP_PORT OPCUA_PORT MODBUS_PORT ALARMS_HTTP_PORT GATEWAY_HTTP_PORT MQTT_PORT

  trap lab_cleanup EXIT
  trap 'exit 130' INT
  trap 'exit 143' TERM
}

compose() {
  docker compose --project-name "$PROJECT" --env-file /dev/null --file "$ROOT/compose.yaml" "$@"
}

# The images are built as the demo builds them, under its project name: that name is written in the
# image, and building under the test's would leave a new set of untagged images on every run.
lab_build() {
  docker compose --env-file /dev/null --file "$ROOT/compose.yaml" build
}

# Extra containers, started with the name "$PROJECT-something", go first.
lab_cleanup() {
  local status=$? names
  set +e
  if declare -F before_cleanup >/dev/null; then before_cleanup; fi
  names="$(docker ps --all --quiet --filter "name=^/${PROJECT}-consumer")"
  # With --volumes, or the anonymous ones that the Mosquitto image declares would stay.
  # shellcheck disable=SC2086
  if [[ -n "$names" ]]; then docker rm --force --volumes $names >/dev/null 2>&1; fi
  # Only this project: its containers, its network and its volumes. Images are shared with the demo.
  compose down --volumes --remove-orphans --timeout 5 >/dev/null 2>&1
  rm -rf "${WORK:?}"
  return "$status"
}

free_of_leftovers() {
  [[ -z "$(docker ps --all --quiet --filter "label=com.docker.compose.project=$PROJECT")" ]] &&
    [[ -z "$(docker volume ls --quiet --filter "label=com.docker.compose.project=$PROJECT")" ]]
}

simulator() { # method, path, [body]
  curl -sf --max-time 3 -X "$1" "http://127.0.0.1:$SIMULATOR_HTTP_PORT/api/$2" \
    -H 'Content-Type: application/json' ${3:+-d "$3"}
}
gateway_api() { curl -sf --max-time 3 "http://127.0.0.1:$GATEWAY_HTTP_PORT/api/status"; }
alarms_api() { curl -sf --max-time 3 "http://127.0.0.1:$ALARMS_HTTP_PORT/api/$1"; }
acknowledge() { # alarm id, who
  curl -sf --max-time 3 -X POST "http://127.0.0.1:$ALARMS_HTTP_PORT/api/alarms/$1/acknowledge" \
    -H 'Content-Type: application/json' -d "{\"by\":\"$2\",\"comment\":\"test\"}" >/dev/null
}

gateway_is() { gateway_api | jq -e "$1"; }
alarms_is() { alarms_api "$1" | jq -e "$2"; }

# Gateway connected to both sides with every tag good, and alarms reading the plant.
all_connected() {
  gateway_is '.links.OPCUA.status == "UP" and .links.MQTT.status == "UP"
      and ([.tags[] | select(.quality == "GOOD")] | length) == 12' &&
    alarms_is status '.links.OPCUA.status == "UP" and all(.tags[]; .quality == "GOOD")'
}

# The retained message of a topic, asked to the broker.
retained() { # tag
  compose exec -T broker mosquitto_sub -h 127.0.0.1 -t "lab/demo/${1//.//}" -C 1 -W 3
}
retained_is() { retained "$1" | jq -e "$2"; }

wait_for() { # description, seconds, command
  local what="$1" end=$((SECONDS + $2))
  shift 2
  until "$@" >/dev/null 2>&1; do
    ((SECONDS < end)) || fail "timeout waiting for: $what"
    sleep 0.2
  done
}
