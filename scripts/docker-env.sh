# Sourced by the scripts that run docker compose.
# shellcheck shell=bash

# A dangling link left in ~/.docker/cli-plugins (by an uninstalled Docker Desktop, typically) makes
# Compose fail with "fork/exec .../docker-buildx: no such file or directory". Without "bake",
# Compose builds by itself and does not run that link.
buildx_link="${DOCKER_CONFIG:-$HOME/.docker}/cli-plugins/docker-buildx"
if [[ -L "$buildx_link" && ! -e "$buildx_link" ]]; then
  echo "Note: $buildx_link is a broken link; building with COMPOSE_BAKE=false." >&2
  export COMPOSE_BAKE=false
fi
unset buildx_link
