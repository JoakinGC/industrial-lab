#!/usr/bin/env bash
# Runs the packaged gateway with Java 21 from Docker, listening on the host's 127.0.0.1.
# Build it first with scripts/mvn.sh package. Arguments go to the application, for example:
#   scripts/run-gateway.sh --gateway.site=lab1
#
# Environment, all optional:
#   GATEWAY_CONFIG              YAML file with your own settings, on top of the default ones
#   GATEWAY_MQTT_USERNAME, GATEWAY_MQTT_PASSWORD
#   GATEWAY_MQTT_TLS_ENABLED    true to use TLS
#   GATEWAY_MQTT_TLS_CAFILE     PEM file with the authority of the broker, if it is a private one
set -euo pipefail

IMAGE="maven:3.9.16-eclipse-temurin-21"
ROOT="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd -P)"
JAR="$ROOT/gateway/target/gateway-0.1.0-SNAPSHOT.jar"

if [[ ! -f "$JAR" ]]; then
  echo "Missing $JAR; run scripts/mvn.sh package first" >&2
  exit 1
fi
# Holds the buffer, which has to survive the container.
mkdir -p "$ROOT/data/gateway"

OPTIONS=()
mount_file() { # host file, path in the container
  if [[ ! -r "$1" ]]; then
    echo "Cannot read $1" >&2
    exit 1
  fi
  OPTIONS+=(-v "$(realpath -- "$1"):$2:ro")
}
if [[ -n "${GATEWAY_CONFIG:-}" ]]; then
  mount_file "$GATEWAY_CONFIG" /app/config/application.yml
fi
if [[ -n "${GATEWAY_MQTT_TLS_CAFILE:-}" ]]; then
  mount_file "$GATEWAY_MQTT_TLS_CAFILE" /app/broker-ca.pem
  OPTIONS+=(-e GATEWAY_MQTT_TLS_CAFILE=/app/broker-ca.pem)
fi
# Only the names: Docker takes the values from here, so they are not in any command line.
for name in GATEWAY_MQTT_USERNAME GATEWAY_MQTT_PASSWORD GATEWAY_MQTT_TLS_ENABLED; do
  if [[ -n "${!name:-}" ]]; then
    export "${name?}"
    OPTIONS+=(-e "$name")
  fi
done

# Host network: the application itself binds to 127.0.0.1 and nothing else is exposed.
exec docker run --rm --init --name industrial-lab-gateway \
  --network host \
  --user "$(id -u):$(id -g)" \
  --memory 512m --memory-swap 512m \
  -v "$JAR:/app/gateway.jar:ro" \
  -v "$ROOT/data/gateway:/app/data" \
  "${OPTIONS[@]}" \
  -w /app \
  --entrypoint java \
  "$IMAGE" -Xmx256m -jar gateway.jar "$@"
