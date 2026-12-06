#!/usr/bin/env bash
set -euo pipefail

# Read-only post-deploy guard. Run from the deployment directory after Compose
# has recreated services; it never stops, updates or removes a container.
compose=(docker compose -f compose.yaml -f compose.vps.yaml -f compose.observability.yaml -f compose.oracle-free.yaml)
fail=0
error() { echo "ERROR: $*" >&2; fail=1; }
container_for() { "${compose[@]}" ps -q "$1" | head -n 1; }
inspect() { docker inspect --format "$1" "$2"; }

ollama="$(container_for ollama)"
[[ -n "$ollama" ]] || error 'serviço ollama não está criado'
if [[ -n "$ollama" ]]; then
  nano="$(inspect '{{.HostConfig.NanoCpus}}' "$ollama")"
  mem="$(inspect '{{.HostConfig.Memory}}' "$ollama")"
  [[ "$nano" == '2000000000' ]] || error "Ollama CPU efetiva=$nano; esperado 2000000000"
  [[ "$mem" == '4294967296' ]] || error "Ollama memória efetiva=$mem; esperado 4294967296"
  envs="$(inspect '{{join .Config.Env "\n"}}' "$ollama")"
  grep -qx 'OLLAMA_KEEP_ALIVE=30m' <<<"$envs" || error 'OLLAMA_KEEP_ALIVE não é 30m'
  grep -qx 'OLLAMA_MAX_LOADED_MODELS=1' <<<"$envs" || error 'OLLAMA_MAX_LOADED_MODELS não é 1'
  grep -qx 'OLLAMA_NUM_PARALLEL=1' <<<"$envs" || error 'OLLAMA_NUM_PARALLEL não é 1'
  grep -qx 'OLLAMA_NUM_THREADS=2' <<<"$envs" || error 'OLLAMA_NUM_THREADS não é 2'
  grep -qx 'OLLAMA_NO_CLOUD=1' <<<"$envs" || error 'OLLAMA_NO_CLOUD não está ativo'
  [[ "$(inspect '{{.State.Running}}' "$ollama")" == 'true' ]] || error 'Ollama não está executando'
  models="$(docker exec "$ollama" ollama list 2>/dev/null || true)"
  for model in lfm3 lfm3-vl lfm3-audio; do
    [[ "$models" == *"$model"* ]] || error "modelo $model não está disponível"
  done
fi

tempo="$(container_for tempo || true)"
[[ -z "$tempo" ]] || error 'Tempo está ativo no perfil Oracle padrão'

slice_quota="$(systemctl show ayla.slice -p CPUQuotaPerSecUSec --value)"
[[ -z "$slice_quota" || "$slice_quota" == 'infinity' || "$slice_quota" == '0' ]] || error "ayla.slice ainda limita CPU: $slice_quota"
slice_memory="$(systemctl show ayla.slice -p MemoryMax --value)"
[[ "$slice_memory" == '10737418240' ]] || error "ayla.slice MemoryMax=$slice_memory; esperado 10 GiB"

api="$(container_for api)"
if [[ -n "$api" ]]; then
  api_env="$(inspect '{{join .Config.Env "\n"}}' "$api")"
  grep -qx 'MANAGEMENT_TRACING_EXPORT_OTLP_ENABLED=false' <<<"$api_env" || error 'API ainda exporta traces para o Tempo desativado'
  grep -qx 'AYLA_LOCAL_MODEL_CONNECT_TIMEOUT_SECONDS=3' <<<"$api_env" || error 'timeout de conexão da API não é 3 s'
  grep -qx 'AYLA_LOCAL_MODEL_TOTAL_TIMEOUT_SECONDS=300' <<<"$api_env" || error 'timeout total da API não é 300 s'
  grep -qx 'AYLA_LOCAL_MODEL_STREAM_INACTIVITY_TIMEOUT_SECONDS=30' <<<"$api_env" || error 'timeout de inatividade do streaming não é 30 s'
fi

for service in postgres api-gateway frontend whatsapp; do
  id="$(container_for "$service" || true)"
  [[ -n "$id" ]] || error "serviço $service não está criado"
  [[ -z "$id" || "$(inspect '{{.State.Running}}' "$id")" == 'true' ]] || error "$service não está executando"
done

if (( fail )); then
  echo 'Verificação Oracle Free: FALHOU.' >&2
  exit 1
fi
echo 'Verificação Oracle Free: OK (Ollama 2 CPU/4 GiB, Tempo desativado, slice e serviços válidos).'
