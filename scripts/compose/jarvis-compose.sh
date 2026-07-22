#!/usr/bin/env bash
# =============================================================================
# jarvis-compose.sh — Docker Compose backend for a fresh clone of Jarvis 2.0.
# -----------------------------------------------------------------------------
# This is the CONTAINER path (Postgres + RabbitMQ + Spring Boot services). It is
# completely separate from the k3s production flow (./jarvis up|status|doctor),
# which is left untouched.
#
# Subcommands:
#   setup            Copy .env.example -> .env if absent; check docker + compose.
#   up [profile]     Build jars+images as needed, then `compose up -d` and wait
#                    for health. profile = infra | core | ai | demo (default core).
#   down [--volumes] Stop + remove containers (volumes preserved unless --volumes).
#   status           `compose ps` + a health summary.
#   logs <svc> [n]   Tail n (default 120) log lines of a compose service.
#   doctor           Check docker, compose, buildx, ports, jars, container health.
#
# The backend runs here; the JavaFX desktop + host audio + PC-control run on the
# HOST (see docs/one-command-startup.md).
# =============================================================================
set -uo pipefail

PROJECT_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
cd "$PROJECT_ROOT"

# --- Config ------------------------------------------------------------------
DC="docker compose"
DOCKERFILE="infra/docker/service.Dockerfile"
JAR_VERSION="1.0.0"
# Services that are built from a module jar (image name = jarvis/<svc>:compose).
CORE_SERVICES=(api-gateway orchestrator memory-service planner-service)
AI_SERVICES=(llm-service)

# Health wait budget.
HEALTH_TIMEOUT_SECONDS="${JARVIS_COMPOSE_HEALTH_TIMEOUT:-240}"

log()  { echo -e "\033[0;36m[INFO]\033[0m $*"; }
warn() { echo -e "\033[1;33m[WARN]\033[0m $*"; }
err()  { echo -e "\033[0;31m[ERROR]\033[0m $*" >&2; }
ok()   { echo -e "\033[0;32m[ OK ]\033[0m $*"; }

# --- Helpers -----------------------------------------------------------------
require_docker() {
  command -v docker >/dev/null 2>&1 || { err "docker not found in PATH"; return 1; }
  docker info >/dev/null 2>&1 || { err "docker daemon is not reachable (is it running?)"; return 1; }
  $DC version >/dev/null 2>&1 || { err "'docker compose' v2+ plugin not available"; return 1; }
}

# services belonging to a profile (used for jar/image builds).
services_for_profile() {
  case "$1" in
    infra) echo "" ;;
    core|demo) echo "${CORE_SERVICES[*]}" ;;
    ai) echo "${AI_SERVICES[*]}" ;;
    *) echo "" ;;
  esac
}

jar_path() { echo "apps/$1/target/$1-${JAR_VERSION}.jar"; }

build_jar_if_missing() {
  local svc="$1" jar; jar="$(jar_path "$svc")"
  if [ -f "$jar" ]; then ok "jar present: $jar"; return 0; fi
  command -v mvn >/dev/null 2>&1 || { err "mvn not found and $jar missing — install Maven or prebuild the jar"; return 1; }
  log "Building jar: mvn -pl apps/$svc -am -DskipTests package"
  mvn -o -pl "apps/$svc" -am -DskipTests -Dspotless.check.skip=true -q package \
    || mvn -pl "apps/$svc" -am -DskipTests -Dspotless.check.skip=true -q package \
    || { err "maven build failed for $svc"; return 1; }
  [ -f "$jar" ] || { err "expected jar not produced: $jar"; return 1; }
  ok "built $jar"
}

# Build the runtime image with plain `docker build` (works even when the buildx
# CLI is older than the version `docker compose --build` requires).
build_image() {
  local svc="$1"
  log "Building image jarvis/$svc:compose"
  docker build -f "$DOCKERFILE" -t "jarvis/$svc:compose" "apps/$svc" >/dev/null \
    || { err "docker build failed for $svc"; return 1; }
  ok "image jarvis/$svc:compose"
}

# Wait until every container of the given profile that HAS a healthcheck is healthy.
wait_for_health() {
  local profile="$1" deadline=$((SECONDS + HEALTH_TIMEOUT_SECONDS))
  log "Waiting up to ${HEALTH_TIMEOUT_SECONDS}s for containers to become healthy..."
  while [ $SECONDS -lt $deadline ]; do
    local ids pending=0 crashed=""
    ids="$($DC --profile "$profile" ps -q 2>/dev/null)"
    [ -z "$ids" ] && { warn "no containers running for profile $profile"; return 1; }
    for id in $ids; do
      local name hh st
      name="$(docker inspect -f '{{.Name}}' "$id" 2>/dev/null | sed 's#^/##')"
      hh="$(docker inspect -f '{{if .State.Health}}{{.State.Health.Status}}{{else}}none{{end}}' "$id" 2>/dev/null)"
      st="$(docker inspect -f '{{.State.Status}}' "$id" 2>/dev/null)"
      case "$st" in restarting|exited|dead) crashed="$crashed $name($st)";; esac
      case "$hh" in starting) pending=$((pending+1));; unhealthy) crashed="$crashed $name(unhealthy)";; esac
    done
    if [ -n "$crashed" ]; then err "container(s) not healthy:$crashed"; return 1; fi
    if [ "$pending" -eq 0 ]; then ok "all healthchecked containers are healthy"; return 0; fi
    sleep 5
  done
  err "timed out waiting for health"; return 1
}

# --- Subcommands -------------------------------------------------------------
cmd_setup() {
  require_docker || return 1
  if [ -f .env ]; then
    ok ".env already present"
  else
    cp .env.example .env
    ok "created .env from .env.example (edit the changeme_* placeholders before real use)"
  fi
  $DC config -q >/dev/null 2>&1 && ok "docker-compose.yml is valid" || { err "docker-compose.yml failed validation"; return 1; }
  local bx; bx="$(docker buildx version 2>/dev/null | awk '{print $2}')"
  log "buildx: ${bx:-none} (this helper uses plain 'docker build', so old buildx is fine)"
}

cmd_up() {
  local profile="${1:-core}"
  require_docker || return 1
  [ -f .env ] || { warn ".env missing — running setup first"; cmd_setup || return 1; }

  # Build jars + images for the services in this profile (infra needs neither).
  local svcs; svcs="$(services_for_profile "$profile")"
  for svc in $svcs; do
    build_jar_if_missing "$svc" || return 1
    build_image "$svc" || return 1
  done

  # infra services are pulled in automatically (they carry every profile).
  log "docker compose --profile $profile up -d"
  $DC --profile "$profile" up -d --no-build || { err "compose up failed"; return 1; }
  wait_for_health "$profile" || { warn "not all containers healthy — see: $0 status / $0 logs <svc>"; return 1; }
  cmd_status "$profile"
}

cmd_down() {
  require_docker || return 1
  if [ "${1:-}" = "--volumes" ]; then
    warn "removing named volumes (Postgres + RabbitMQ data will be LOST)"
    $DC --profile infra --profile core --profile ai --profile demo down --volumes --remove-orphans
  else
    $DC --profile infra --profile core --profile ai --profile demo down --remove-orphans
    ok "stack stopped (named volumes preserved; use 'down --volumes' to wipe data)"
  fi
}

cmd_status() {
  require_docker || return 1
  local profile="${1:-core}"
  echo "=== docker compose ps (profile: $profile) ==="
  $DC --profile "$profile" ps
  echo
  echo "=== health summary ==="
  local ids; ids="$($DC --profile "$profile" ps -q 2>/dev/null)"
  [ -z "$ids" ] && { warn "no containers"; return 0; }
  for id in $ids; do
    local name hh
    name="$(docker inspect -f '{{.Name}}' "$id" | sed 's#^/##')"
    hh="$(docker inspect -f '{{if .State.Health}}{{.State.Health.Status}}{{else}}(no healthcheck){{end}}' "$id")"
    printf "  %-32s %s\n" "$name" "$hh"
  done
}

cmd_logs() {
  require_docker || return 1
  local svc="${1:-}"; local n="${2:-120}"
  [ -z "$svc" ] && { err "usage: $0 logs <service> [lines]"; return 1; }
  $DC --profile infra --profile core --profile ai --profile demo logs --tail="$n" "$svc"
}

cmd_doctor() {
  local rc=0
  echo "=== Jarvis compose doctor ==="
  if command -v docker >/dev/null 2>&1; then ok "docker: $(docker --version | awk '{print $3}' | tr -d ,)"; else err "docker missing"; rc=1; fi
  if docker info >/dev/null 2>&1; then ok "docker daemon reachable"; else err "docker daemon not reachable"; rc=1; fi
  if $DC version >/dev/null 2>&1; then ok "compose: $($DC version --short 2>/dev/null)"; else err "docker compose plugin missing"; rc=1; fi
  local bx; bx="$(docker buildx version 2>/dev/null | awk '{print $2}')"; log "buildx: ${bx:-none}"
  [ -f .env ] && ok ".env present" || warn ".env missing (run: $0 setup)"
  $DC config -q >/dev/null 2>&1 && ok "docker-compose.yml valid" || { err "docker-compose.yml invalid"; rc=1; }

  echo "--- host port availability (loopback binds) ---"
  # shellcheck disable=SC1091
  [ -f .env ] && set -a && . ./.env && set +a
  for pair in "postgres:${POSTGRES_PORT:-5432}" "rabbitmq:${RABBITMQ_PORT:-5672}" \
              "rabbitmq-mgmt:${RABBITMQ_MGMT_PORT:-15672}" "api-gateway:${JARVIS_API_GATEWAY_PORT:-8080}" \
              "orchestrator:${JARVIS_ORCHESTRATOR_PORT:-8083}" "planner:${JARVIS_PLANNER_PORT:-8092}" \
              "memory:${JARVIS_MEMORY_SERVICE_PORT:-8093}"; do
    local svc="${pair%%:*}" port="${pair##*:}"
    if (exec 3<>"/dev/tcp/127.0.0.1/$port") 2>/dev/null; then
      exec 3>&- 3<&-
      warn "port $port ($svc) is already in use on 127.0.0.1"
    else
      ok "port $port ($svc) free"
    fi
  done

  echo "--- module jars ---"
  for svc in "${CORE_SERVICES[@]}"; do
    [ -f "$(jar_path "$svc")" ] && ok "jar: $svc" || warn "jar missing: $svc (built on demand by '$0 up')"
  done

  echo "--- running container health ---"
  local any=0
  for id in $(docker ps -q --filter "label=com.jarvis.stack=jarvis" 2>/dev/null); do
    any=1
    local name hh; name="$(docker inspect -f '{{.Name}}' "$id" | sed 's#^/##')"
    hh="$(docker inspect -f '{{if .State.Health}}{{.State.Health.Status}}{{else}}(no healthcheck){{end}}' "$id")"
    printf "  %-32s %s\n" "$name" "$hh"
  done
  [ "$any" -eq 0 ] && log "no jarvis compose containers running"
  return $rc
}

usage() {
  sed -n '2,30p' "${BASH_SOURCE[0]}" | sed 's/^# \{0,1\}//'
}

main() {
  local cmd="${1:-}"; shift || true
  case "$cmd" in
    setup)  cmd_setup "$@" ;;
    up)     cmd_up "$@" ;;
    down)   cmd_down "$@" ;;
    status) cmd_status "$@" ;;
    logs)   cmd_logs "$@" ;;
    doctor) cmd_doctor "$@" ;;
    ""|-h|--help|help) usage ;;
    *) err "unknown subcommand: $cmd"; usage; return 1 ;;
  esac
}

main "$@"
