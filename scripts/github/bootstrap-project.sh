#!/usr/bin/env bash
#
# bootstrap-project.sh
# --------------------------------------------------------------------------
# Idempotently provision the GitHub project surface for gajdukiewicz00/Jarvis2.0
# from the checked-in definitions under `.github/project-bootstrap/`:
#
#   * labels     <- .github/project-bootstrap/labels.json
#   * milestones <- .github/project-bootstrap/milestones.json
#   * issues     <- .github/project-bootstrap/issues/*.md   (YAML front-matter)
#
# Design goals:
#   * SAFE TO RE-RUN. Labels use `gh label create --force` (create-or-update);
#     milestones are created only if a same-titled one is absent; issues are
#     created only if no OPEN issue with the same title already exists.
#   * A single item failing (already exists, transient error) does NOT abort the
#     whole run — every step is best-effort and the script prints a summary.
#   * `--dry-run` shows exactly what would happen and mutates nothing.
#
# Requirements: `gh` (authenticated) and `python3`.
#
# Usage:
#   scripts/github/bootstrap-project.sh [--dry-run] [--repo <owner/name>]
#
# The lead runs this — it is the `gh`-executing half of the bootstrap.
# --------------------------------------------------------------------------

# Intentionally NOT `set -e`: we continue past individual item failures.
set -uo pipefail

# --------------------------------------------------------------------------
# Arg parsing
# --------------------------------------------------------------------------
DRY_RUN=false
REPO=""

usage() {
  cat <<'USAGE'
Usage: bootstrap-project.sh [--dry-run] [--repo <owner/name>]

  --dry-run          Print what would be created/updated; make no changes.
  --repo <owner/name> Target repository (default: the `gh` current repo).
  -h, --help         Show this help.
USAGE
}

while [[ $# -gt 0 ]]; do
  case "$1" in
    --dry-run) DRY_RUN=true; shift ;;
    --repo)    REPO="${2:-}"; shift 2 ;;
    --repo=*)  REPO="${1#*=}"; shift ;;
    -h|--help) usage; exit 0 ;;
    *) echo "Unknown argument: $1" >&2; usage; exit 2 ;;
  esac
done

# --------------------------------------------------------------------------
# Locate the bootstrap definitions relative to this script
# --------------------------------------------------------------------------
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "$SCRIPT_DIR/../.." && pwd)"
BOOTSTRAP_DIR="$REPO_ROOT/.github/project-bootstrap"
LABELS_JSON="$BOOTSTRAP_DIR/labels.json"
MILESTONES_JSON="$BOOTSTRAP_DIR/milestones.json"
ISSUES_DIR="$BOOTSTRAP_DIR/issues"

# --------------------------------------------------------------------------
# Small helpers
# --------------------------------------------------------------------------
c_info()  { printf '\033[0;36m%s\033[0m\n' "$*"; }
c_ok()    { printf '\033[0;32m%s\033[0m\n' "$*"; }
c_warn()  { printf '\033[0;33m%s\033[0m\n' "$*"; }
c_err()   { printf '\033[0;31m%s\033[0m\n' "$*" >&2; }
hr()      { printf '%s\n' "----------------------------------------------------------------"; }

# run <cmd...> — echo the command; execute unless --dry-run.
run() {
  printf '  + %s\n' "$*"
  if ! $DRY_RUN; then
    "$@"
  fi
}

# gh_read <cmd...> — a non-mutating gh query. Tolerates failure (offline /
# unauthenticated during --dry-run) by returning empty instead of aborting.
gh_read() {
  "$@" 2>/dev/null || true
}

die() { c_err "ERROR: $*"; exit 1; }

# --------------------------------------------------------------------------
# Preconditions
# --------------------------------------------------------------------------
command -v python3 >/dev/null 2>&1 || die "python3 is required."
command -v gh      >/dev/null 2>&1 || die "GitHub CLI 'gh' is required (https://cli.github.com)."
[[ -f "$LABELS_JSON" ]]     || die "Missing $LABELS_JSON"
[[ -f "$MILESTONES_JSON" ]] || die "Missing $MILESTONES_JSON"
[[ -d "$ISSUES_DIR" ]]      || die "Missing issues dir $ISSUES_DIR"

# Validate the JSON up front so a typo fails loudly, not mid-run.
python3 -c "import json,sys; json.load(open('$LABELS_JSON'))"     || die "labels.json is not valid JSON."
python3 -c "import json,sys; json.load(open('$MILESTONES_JSON'))" || die "milestones.json is not valid JSON."

if $DRY_RUN; then
  c_warn "DRY RUN — no changes will be made."
else
  gh auth status >/dev/null 2>&1 || die "gh is not authenticated. Run: gh auth login"
fi

# Resolve the target repo (owner/name) for `gh api` calls.
if [[ -z "$REPO" ]]; then
  REPO="$(gh_read gh repo view --json nameWithOwner -q .nameWithOwner)"
fi
if [[ -z "$REPO" ]]; then
  if $DRY_RUN; then
    REPO="gajdukiewicz00/Jarvis2.0"
    c_warn "Could not resolve repo from gh; assuming $REPO for dry-run."
  else
    die "Could not determine target repo. Pass --repo <owner/name>."
  fi
fi
REPO_FLAG=(--repo "$REPO")

c_info "Target repository: $REPO"
hr

# Counters
labels_done=0; labels_fail=0
ms_created=0;  ms_skipped=0; ms_fail=0
iss_created=0; iss_skipped=0; iss_fail=0

# ==========================================================================
# 1) LABELS  (create-or-update via --force)
# ==========================================================================
c_info "==> Labels"
while IFS=$'\t' read -r name color desc; do
  [[ -z "$name" ]] && continue
  if run gh label create "$name" "${REPO_FLAG[@]}" --color "$color" --description "$desc" --force; then
    labels_done=$((labels_done + 1))
  else
    c_warn "    label '$name' could not be created/updated (continuing)."
    labels_fail=$((labels_fail + 1))
  fi
done < <(python3 - "$LABELS_JSON" <<'PY'
import json, sys
for d in json.load(open(sys.argv[1])):
    print("\t".join([d["name"], d["color"], d.get("description", "")]))
PY
)
hr

# ==========================================================================
# 2) MILESTONES  (create only if a same-titled milestone is absent)
# ==========================================================================
c_info "==> Milestones"

# Fetch existing milestone titles once (all states). Tolerant on failure.
existing_ms="$(gh_read gh api "repos/$REPO/milestones?state=all&per_page=100" --paginate --jq '.[].title')"

while IFS=$'\t' read -r title state description; do
  [[ -z "$title" ]] && continue
  if printf '%s\n' "$existing_ms" | grep -Fxq "$title"; then
    printf '  = milestone exists, skipping: %s\n' "$title"
    ms_skipped=$((ms_skipped + 1))
    continue
  fi
  if run gh api -X POST "repos/$REPO/milestones" \
        -f "title=$title" -f "state=${state:-open}" -f "description=$description"; then
    ms_created=$((ms_created + 1))
  else
    c_warn "    milestone '$title' could not be created (continuing)."
    ms_fail=$((ms_fail + 1))
  fi
done < <(python3 - "$MILESTONES_JSON" <<'PY'
import json, sys
for m in json.load(open(sys.argv[1])):
    print("\t".join([m["title"], m.get("state", "open"), m.get("description", "")]))
PY
)
hr

# ==========================================================================
# 3) ISSUES  (create only if no OPEN issue with the same title exists)
# ==========================================================================
c_info "==> Issues"

shopt -s nullglob
issue_files=("$ISSUES_DIR"/*.md)
shopt -u nullglob

if [[ ${#issue_files[@]} -eq 0 ]]; then
  c_warn "No issue files found in $ISSUES_DIR"
fi

for f in "${issue_files[@]}"; do
  body_tmp="$(mktemp)"
  # Parse front-matter -> "title<US>labels_csv<US>milestone"; write body to body_tmp.
  meta="$(python3 - "$f" "$body_tmp" <<'PY'
import json, sys

path, body_out = sys.argv[1], sys.argv[2]
text = open(path, encoding="utf-8").read()
lines = text.splitlines()

title = ""
labels = []
milestone = ""
body_start = 0

if lines and lines[0].strip() == "---":
    # find closing '---'
    end = None
    for i in range(1, len(lines)):
        if lines[i].strip() == "---":
            end = i
            break
    if end is not None:
        for ln in lines[1:end]:
            if ":" not in ln:
                continue
            key, _, val = ln.partition(":")
            key = key.strip()
            val = val.strip()
            if key == "title":
                title = json.loads(val) if val.startswith('"') else val
            elif key == "labels":
                try:
                    labels = json.loads(val)
                except Exception:
                    labels = [x.strip().strip('"') for x in val.strip("[]").split(",") if x.strip()]
            elif key == "milestone":
                milestone = json.loads(val) if val.startswith('"') else val
        body_start = end + 1

body = "\n".join(lines[body_start:]).lstrip("\n")
with open(body_out, "w", encoding="utf-8") as fh:
    fh.write(body)

US = "\x1f"
sys.stdout.write(US.join([title, ",".join(labels), milestone]))
PY
)"

  title="${meta%%$'\x1f'*}"
  rest="${meta#*$'\x1f'}"
  labels_csv="${rest%%$'\x1f'*}"
  milestone="${rest##*$'\x1f'}"

  if [[ -z "$title" ]]; then
    c_warn "  skipping $f — could not parse a title."
    rm -f "$body_tmp"
    iss_fail=$((iss_fail + 1))
    continue
  fi

  # Does an OPEN issue with this exact title already exist?
  existing_title="$(gh_read gh issue list "${REPO_FLAG[@]}" --state open --limit 200 \
      --search "in:title \"$title\"" --json title \
      --jq ".[] | select(.title == \"$(printf '%s' "$title" | sed 's/\\/\\\\/g; s/"/\\"/g')\") | .title" | head -n1)"

  if [[ -n "$existing_title" ]]; then
    printf '  = open issue exists, skipping: %s\n' "$title"
    iss_skipped=$((iss_skipped + 1))
    rm -f "$body_tmp"
    continue
  fi

  # Build --label args from the CSV.
  label_args=()
  IFS=',' read -r -a _labels <<< "$labels_csv"
  for l in "${_labels[@]}"; do
    l="$(printf '%s' "$l" | sed 's/^ *//; s/ *$//')"
    [[ -n "$l" ]] && label_args+=(--label "$l")
  done

  ms_args=()
  [[ -n "$milestone" ]] && ms_args=(--milestone "$milestone")

  if run gh issue create "${REPO_FLAG[@]}" --title "$title" \
        --body-file "$body_tmp" "${label_args[@]}" "${ms_args[@]}"; then
    iss_created=$((iss_created + 1))
  else
    c_warn "    issue '$title' could not be created (continuing)."
    iss_fail=$((iss_fail + 1))
  fi
  rm -f "$body_tmp"
done
hr

# ==========================================================================
# Summary
# ==========================================================================
c_info "==> Summary"
printf '  Labels:     %d processed, %d failed\n' "$labels_done" "$labels_fail"
printf '  Milestones: %d created, %d skipped (exist), %d failed\n' "$ms_created" "$ms_skipped" "$ms_fail"
printf '  Issues:     %d created, %d skipped (exist), %d failed\n' "$iss_created" "$iss_skipped" "$iss_fail"
if $DRY_RUN; then
  c_warn "DRY RUN complete — nothing was changed."
else
  c_ok "Bootstrap complete."
fi

# Exit non-zero only if a hard failure happened (not for skips).
if [[ $((labels_fail + ms_fail + iss_fail)) -gt 0 ]]; then
  exit 1
fi
exit 0
