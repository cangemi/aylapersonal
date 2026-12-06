#!/usr/bin/env bash
set -euo pipefail

tag="${1:-}"
if [[ ! "$tag" =~ ^(latest|sha-[0-9a-f]{40})$ ]]; then
  echo 'Uso: bash scripts/Rollback-Oracle-Free.sh sha-<40-hex>' >&2
  exit 2
fi
[[ -f .env ]] || { echo 'ERROR: .env não encontrado.' >&2; exit 1; }

compose=(docker compose -f compose.yaml -f compose.vps.yaml -f compose.observability.yaml -f compose.oracle-free.yaml)
export AYLA_IMAGE_TAG="$tag"
"${compose[@]}" config --quiet
"${compose[@]}" pull api frontend whatsapp
"${compose[@]}" up -d --no-build --remove-orphans --wait --wait-timeout 300 api frontend whatsapp
bash scripts/Verify-Oracle-Free.sh
echo "Rollback concluído para $tag; volumes e bancos não foram alterados."
