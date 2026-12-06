#!/usr/bin/env bash
set -euo pipefail

# Oracle default: Tempo is disabled, but an older container may still exist
# because Compose profiles do not remove an already-created profiled service.
# Removing the container does not remove tempo_data.
compose=(docker compose -f compose.yaml -f compose.vps.yaml -f compose.observability.yaml -f compose.oracle-free.yaml)
tempo="$("${compose[@]}" --profile tempo ps -q tempo 2>/dev/null || true)"
if [[ -n "$tempo" ]]; then
  echo 'Removing previously active Tempo container(s); preserving tempo_data.'
  "${compose[@]}" --profile tempo rm --stop --force tempo
fi
