#!/usr/bin/env bash
# Runs the packaged simulator with Java 21 from Docker, listening on the host's 127.0.0.1.
# Build it first with scripts/mvn.sh package. Arguments go to the application, for example:
#   scripts/run-simulator.sh --server.port=8191
set -euo pipefail

IMAGE="maven:3.9.16-eclipse-temurin-21"
ROOT="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd -P)"
JAR="$ROOT/simulator/target/simulator-0.1.0-SNAPSHOT.jar"

if [[ ! -f "$JAR" ]]; then
  echo "Missing $JAR; run scripts/mvn.sh package first" >&2
  exit 1
fi
mkdir -p "$ROOT/data"

# Host network: the application itself binds to 127.0.0.1 and nothing else is exposed.
exec docker run --rm --init --name industrial-lab-simulator \
  --network host \
  --user "$(id -u):$(id -g)" \
  --memory 512m --memory-swap 512m \
  -v "$JAR:/app/simulator.jar:ro" \
  -v "$ROOT/data:/app/data" \
  -w /app \
  --entrypoint java \
  "$IMAGE" -Xmx256m -jar simulator.jar "$@"
