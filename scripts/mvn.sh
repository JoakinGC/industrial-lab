#!/usr/bin/env bash
# Runs Maven with JDK 21 inside Docker, so the host needs neither. Usage: scripts/mvn.sh verify
set -euo pipefail

IMAGE="maven:3.9.16-eclipse-temurin-21"
ROOT="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd -P)"
# Created here, as the calling user: Docker would create a missing mount point as root.
CACHE="$ROOT/.cache/m2"
mkdir -p "$CACHE"

TTY=()
if [[ -t 0 && -t 1 ]]; then TTY=(-t -i); fi

exec docker run --rm --init "${TTY[@]}" \
  --user "$(id -u):$(id -g)" \
  --memory 1500m --memory-swap 1500m \
  -v "$ROOT:/workspace" \
  -v "$CACHE:/var/maven/.m2" \
  -w /workspace \
  -e HOME=/var/maven \
  -e MAVEN_CONFIG=/var/maven/.m2 \
  -e MAVEN_OPTS="${MAVEN_OPTS:--Xmx512m}" \
  "$IMAGE" mvn -Duser.home=/var/maven --batch-mode --no-transfer-progress "$@"
