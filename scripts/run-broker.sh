#!/usr/bin/env bash
# Runs a Mosquitto broker for development on 127.0.0.1:1884, or on the port given as argument.
# It accepts anybody and forgets everything when it stops.
set -euo pipefail

PORT="${1:-1884}"

exec docker run --rm --init --name industrial-lab-broker \
  --memory 64m \
  -p "127.0.0.1:$PORT:1883" \
  eclipse-mosquitto:2.0.23 mosquitto -c /mosquitto-no-auth.conf
