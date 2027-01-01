#!/usr/bin/env bash
# Builds and starts the whole laboratory with docker compose, waits until it is healthy and says
# where to look. Only Docker is needed. Stopping it keeps the data unless you ask otherwise.
set -euo pipefail

ROOT="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd -P)"
cd "$ROOT"
# shellcheck source=scripts/docker-env.sh
. "$ROOT/scripts/docker-env.sh"

if ! docker compose version >/dev/null 2>&1; then
  echo "Docker with the compose plugin is needed" >&2
  exit 1
fi

echo "Building and starting; the first time downloads images and libraries, and takes a few minutes."
if ! docker compose up --build --detach --wait --wait-timeout 180; then
  echo >&2
  echo "It did not start. State and last lines of the logs:" >&2
  docker compose ps --all >&2 || true
  docker compose logs --tail 15 >&2 || true
  echo >&2
  echo "If a port is taken, change it in .env (see .env.example)." >&2
  echo "To remove what was started: docker compose down" >&2
  exit 1
fi

# Asked to compose, so that ports changed in .env are the ones shown.
address() { docker compose port "$1" "$2"; }

reach="Everything is on 127.0.0.1 only."
if docker compose config | grep -q 'host_ip:' && docker compose config | grep 'host_ip:' | grep -qv '127\.0\.0\.1'; then
  reach="The panels are ALSO open to your network, without passwords (see LAN_IP in .env)."
fi

cat <<EOF

The laboratory is running:

  Plant simulator  http://$(address simulator 8091)/
  Alarms           http://$(address alarms 8092)/
  Gateway          http://$(address gateway 8093)/

  Also: MQTT on $(address broker 1883) (topics lab/demo/#), OPC UA and Modbus TCP of the plant.
  $reach
  A development tool: it must not control a real plant.

To stop it, keeping alarms, recordings and buffered messages:
  cd $ROOT && docker compose down
To stop it and DELETE that data:
  cd $ROOT && docker compose down --volumes
EOF
