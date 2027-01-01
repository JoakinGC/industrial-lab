#!/usr/bin/env bash
# Builds the web panels into <app>/ui/dist, which Maven then packages. Without arguments it builds
# the three of them; otherwise, the ones named: scripts/build-ui.sh gateway alarms
set -euo pipefail

ROOT="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd -P)"
APPS=(simulator gateway alarms)
if (($# > 0)); then
  for app in "$@"; do
    if [[ ! " ${APPS[*]} " == *" $app "* ]]; then
      echo "Unknown panel '$app'; choose among: ${APPS[*]}" >&2
      exit 2
    fi
  done
  APPS=("$@")
fi

# Node 22: the one in use, or through nvm if it is there.
if [[ "$(node --version 2>/dev/null)" != v22.* && -s "${NVM_DIR:-$HOME/.nvm}/nvm.sh" ]]; then
  set +u
  # shellcheck disable=SC1091
  . "${NVM_DIR:-$HOME/.nvm}/nvm.sh" --no-use
  nvm use 22 >/dev/null
  set -u
fi

for app in "${APPS[@]}"; do
  echo "== $app/ui"
  (cd "$ROOT/$app/ui" && npm ci --no-audit --no-fund && npm run build)
done
