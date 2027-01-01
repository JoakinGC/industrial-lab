#!/usr/bin/env bash
# Runs the packaged alarm engine with Java 21 from Docker, listening on the host's 127.0.0.1.
# Build it first with scripts/mvn.sh package. Arguments go to the application, for example:
#   scripts/run-alarms.sh --alarms.escalate-after=5m
#
# Environment, all optional:
#   ALARMS_CONFIG               YAML file with your own settings, on top of the default ones
#   ALARMS_WEBHOOK_URL          where to post the notices; without it there is no webhook
#   ALARMS_WEBHOOK_TOKEN        sent to the webhook as "Authorization: Bearer"
#   ALARMS_TELEGRAM_TOKEN, ALARMS_TELEGRAM_CHAT_ID
#                               bot and chat; Telegram is used only if both are given
set -euo pipefail

IMAGE="maven:3.9.16-eclipse-temurin-21"
ROOT="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd -P)"
JAR="$ROOT/alarms/target/alarms-0.1.0-SNAPSHOT.jar"

if [[ ! -f "$JAR" ]]; then
  echo "Missing $JAR; run scripts/mvn.sh package first" >&2
  exit 1
fi
# Holds the database, which has to survive the container.
mkdir -p "$ROOT/data/alarms"

OPTIONS=()
if [[ -n "${ALARMS_CONFIG:-}" ]]; then
  if [[ ! -r "$ALARMS_CONFIG" ]]; then
    echo "Cannot read $ALARMS_CONFIG" >&2
    exit 1
  fi
  OPTIONS+=(-v "$(realpath -- "$ALARMS_CONFIG"):/app/config/application.yml:ro")
fi
# Only the names: Docker takes the values from here, so they are not in any command line.
for name in ALARMS_WEBHOOK_URL ALARMS_WEBHOOK_TOKEN ALARMS_TELEGRAM_TOKEN ALARMS_TELEGRAM_CHAT_ID; do
  if [[ -n "${!name:-}" ]]; then
    export "${name?}"
    OPTIONS+=(-e "$name")
  fi
done

# Host network: the application itself binds to 127.0.0.1 and nothing else is exposed.
exec docker run --rm --init --name industrial-lab-alarms \
  --network host \
  --user "$(id -u):$(id -g)" \
  --memory 512m --memory-swap 512m \
  -v "$JAR:/app/alarms.jar:ro" \
  -v "$ROOT/data/alarms:/app/data" \
  "${OPTIONS[@]}" \
  -w /app \
  --entrypoint java \
  "$IMAGE" -Xmx256m -jar alarms.jar "$@"
