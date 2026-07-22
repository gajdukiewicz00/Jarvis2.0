#!/usr/bin/env bash
# =============================================================================
# apply-host-endpoints.sh — declarative, node-IP-discovered host bridge wiring.
# =============================================================================
# The Jarvis stack routes some in-cluster traffic back to processes running on
# the workstation HOST via selectorless Services whose Endpoints must carry the
# node's current InternalIP:
#
#   host-pc-control          :8084                (real, non-stub pc-control)
#   vision-security-service  :8094                (camera/screen access)
#   host-model-daemon        :18080/18081/18082   (llama.cpp brain)
#   host-tts-daemon          :18090  + NetworkPolicy (Piper neural TTS)
#
# Historically these were hand-patched with `kubectl patch`, which drifted to
# placeholder (192.0.2.1) or stale (10.113.0.176) IPs and could not be rebuilt
# from git. This script is the DECLARATIVE replacement:
#
#   1. Discover the current node InternalIP via kubectl (no hardcoded IP).
#   2. Render scripts/infra/host-endpoints/*.tmpl with that IP -> rendered/.
#   3. Print the exact `kubectl apply -f` command (does NOT apply by default).
#
# Rendering is idempotent and side-effect free; `kubectl apply` of the rendered
# manifests is a declarative overwrite, safe to re-run after every reboot/DHCP
# change or `kubectl apply -k` (which resets the base placeholders).
#
# Usage:
#   scripts/infra/apply-host-endpoints.sh                 # render + print apply cmd
#   scripts/infra/apply-host-endpoints.sh --render        # same (explicit)
#   scripts/infra/apply-host-endpoints.sh --print         # print rendered YAML to stdout
#   scripts/infra/apply-host-endpoints.sh --apply         # render THEN kubectl apply
#   scripts/infra/apply-host-endpoints.sh --ip=10.0.0.5   # override discovery
#   JARVIS_HOST_IP=10.0.0.5 scripts/infra/apply-host-endpoints.sh
#   scripts/infra/apply-host-endpoints.sh --namespace=jarvis-prod
# =============================================================================
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
TMPL_DIR="${SCRIPT_DIR}/host-endpoints"
OUT_DIR="${TMPL_DIR}/rendered"

NAMESPACE="${JARVIS_NAMESPACE:-jarvis-prod}"
HOST_IP="${JARVIS_HOST_IP:-}"
MODE="render"   # render | print | apply

# RFC 5737 TEST-NET placeholders + a known stale IP we must never render.
PLACEHOLDER_PREFIXES=("192.0.2." "198.51.100." "203.0.113." "10.113.")

log()  { echo -e "\033[0;36m[INFO]\033[0m $*" >&2; }
warn() { echo -e "\033[1;33m[WARN]\033[0m $*" >&2; }
err()  { echo -e "\033[0;31m[ERROR]\033[0m $*" >&2; }
ok()   { echo -e "\033[0;32m[ OK ]\033[0m $*" >&2; }

usage() {
  sed -n '2,40p' "${BASH_SOURCE[0]}" | sed 's/^# \{0,1\}//'
}

for arg in "$@"; do
  case "${arg}" in
    --ip=*)        HOST_IP="${arg#*=}" ;;
    --namespace=*) NAMESPACE="${arg#*=}" ;;
    --render)      MODE="render" ;;
    --print)       MODE="print" ;;
    --apply)       MODE="apply" ;;
    --help|-h)     usage; exit 0 ;;
    *) err "unknown argument: ${arg}"; usage >&2; exit 1 ;;
  esac
done

# --- kubectl resolution (plain kubectl, else sudo k3s kubectl) ---------------
KCTL=""
resolve_kubectl() {
  if kubectl version >/dev/null 2>&1 && kubectl get nodes >/dev/null 2>&1; then
    KCTL="kubectl"
  elif sudo -n k3s kubectl version >/dev/null 2>&1; then
    KCTL="sudo -n k3s kubectl"
  elif command -v k3s >/dev/null 2>&1; then
    KCTL="sudo -n k3s kubectl"
  else
    KCTL="kubectl"
  fi
}

# --- node InternalIP discovery (never hardcoded) -----------------------------
discover_node_ip() {
  $KCTL get nodes \
    -o jsonpath='{.items[0].status.addresses[?(@.type=="InternalIP")].address}' \
    2>/dev/null | awk '{print $1}'
}

valid_ipv4() {
  [[ "$1" =~ ^([0-9]+\.){3}[0-9]+$ ]] || return 1
  local a b c d; IFS='.' read -r a b c d <<<"$1"
  for o in "$a" "$b" "$c" "$d"; do (( o >= 0 && o <= 255 )) || return 1; done
  return 0
}

reject_placeholder() {
  local ip="$1" p
  [[ "$ip" == "0.0.0.0" || "$ip" == "127.0.0.1" ]] && return 1
  for p in "${PLACEHOLDER_PREFIXES[@]}"; do
    [[ "$ip" == "${p}"* ]] && return 1
  done
  return 0
}

# --- resolve the IP ----------------------------------------------------------
resolve_kubectl
if [[ -z "$HOST_IP" ]]; then
  log "discovering node InternalIP via: ${KCTL} get nodes ..."
  HOST_IP="$(discover_node_ip || true)"
fi
if [[ -z "$HOST_IP" ]]; then
  err "could not discover node InternalIP. Pass --ip=ADDR or set JARVIS_HOST_IP."
  exit 1
fi
if ! valid_ipv4 "$HOST_IP"; then
  err "'$HOST_IP' is not a valid IPv4."
  exit 1
fi
if ! reject_placeholder "$HOST_IP"; then
  err "refusing to render placeholder/stale/loopback IP '$HOST_IP'."
  err "  (blocked prefixes: ${PLACEHOLDER_PREFIXES[*]} plus 0.0.0.0/127.0.0.1)"
  exit 1
fi
ok "node InternalIP = ${HOST_IP}  (namespace ${NAMESPACE})"

# --- render ------------------------------------------------------------------
shopt -s nullglob
tmpls=("${TMPL_DIR}"/*.tmpl)
(( ${#tmpls[@]} )) || { err "no templates in ${TMPL_DIR}"; exit 1; }

render_one() {  # $1 = template path -> prints rendered YAML to stdout
  sed -e "s/__NODE_IP__/${HOST_IP}/g" -e "s/__NAMESPACE__/${NAMESPACE}/g" "$1"
}

if [[ "$MODE" == "print" ]]; then
  for t in "${tmpls[@]}"; do echo "---"; render_one "$t"; done
  exit 0
fi

mkdir -p "$OUT_DIR"
rendered_files=()
for t in "${tmpls[@]}"; do
  base="$(basename "$t" .tmpl)"
  out="${OUT_DIR}/${base}"
  render_one "$t" > "$out"
  rendered_files+=("$out")
  ok "rendered ${out}  (ip=${HOST_IP})"
done

# --- apply or print the apply command ----------------------------------------
APPLY_CMD="${KCTL} -n ${NAMESPACE} apply -f ${OUT_DIR}/"
if [[ "$MODE" == "apply" ]]; then
  warn "applying rendered host-bridge manifests to LIVE cluster ${NAMESPACE}"
  $KCTL -n "$NAMESPACE" apply -f "${OUT_DIR}/"
  echo >&2
  $KCTL -n "$NAMESPACE" get endpoints \
    host-pc-control vision-security-service host-model-daemon host-tts-daemon \
    -o wide 2>&1 | sed 's/^/  /' >&2
  ok "host bridges wired to ${HOST_IP}"
else
  echo >&2
  ok "render complete — ${#rendered_files[@]} manifest(s) in ${OUT_DIR}/"
  log "review:  git --no-pager diff --no-index <(true) ${OUT_DIR}/  # or just open the dir"
  log "apply (declarative, idempotent):"
  echo "    ${APPLY_CMD}"
  log "restart voice-gateway afterwards so it re-probes Piper TTS:"
  echo "    ${KCTL} -n ${NAMESPACE} rollout restart deployment/voice-gateway"
fi
