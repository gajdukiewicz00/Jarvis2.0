#!/usr/bin/env bash
# =============================================================================
# jarvis-desktop-app.sh — launch the Jarvis desktop Control Center from the
# prebuilt jar (fast; used by the desktop icon). Runs the SHELL entry point
# (DesktopAppApplicationKt) — NOT the legacy bootstrapper.
# =============================================================================
set -uo pipefail
ROOT="/home/kwaqa/Jarvis/Jarvis2.0"
JAR="$ROOT/apps/desktop-javafx/target/desktop-javafx-1.0.0.jar"
JAVA="/usr/lib/jvm/java-21-openjdk-amd64/bin/java"
[ -x "$JAVA" ] || JAVA="$(command -v java)"
LOG="$HOME/.jarvis/logs/desktop-app.log"; mkdir -p "$(dirname "$LOG")"

# Point at the running k3s ingress so login works (api.jarvis.local -> node IP).
export JARVIS_API_BASE_URL="${JARVIS_API_BASE_URL:-https://api.jarvis.local}"
# Default voice recognition + response language to Russian (override with
# JARVIS_VOICE_LANGUAGE=en-US). Otherwise the desktop's saved locale keeps STT on
# the English Vosk model.
export JARVIS_VOICE_LANGUAGE="${JARVIS_VOICE_LANGUAGE:-ru-RU}"
unset JARVIS_RUNTIME_MODE 2>/dev/null || true

cd "$ROOT"

# ---- Kill any previously-running desktop instance BEFORE (re)building the jar. ----
# Rebuilding the jar while an old JVM still has it memory-mapped corrupts that
# process's lazy class-loading (NoClassDefFoundError: TransportErrorFormatter /
# logback rolling helpers) and leaves a stale duplicate. So: stop our own desktop
# instances first, THEN rebuild, THEN launch exactly one. Match only java procses
# running THIS jar; never this shell (comm=bash) or the pgrep itself.
kill_desktop_instances() {
  local sig="$1" pid comm
  for pid in $(pgrep -f 'desktop-javafx-1.0.0.jar' 2>/dev/null); do
    [ "$pid" = "$$" ] && continue
    comm="$(cat "/proc/$pid/comm" 2>/dev/null || true)"
    case "$comm" in *java*) kill "$sig" "$pid" 2>/dev/null || true ;; esac
  done
}
if pgrep -f 'desktop-javafx-1.0.0.jar' 2>/dev/null | grep -q .; then
  echo "=== stopping previous desktop instance(s) before rebuild $(date) ===" >>"$LOG"
  kill_desktop_instances -TERM
  for _ in 1 2 3 4 5; do
    pgrep -f 'desktop-javafx-1.0.0.jar' 2>/dev/null | while read -r p; do
      [ "$p" = "$$" ] && continue; grep -q java "/proc/$p/comm" 2>/dev/null && echo x; done | grep -q x || break
    sleep 1
  done
  kill_desktop_instances -KILL
fi

# Rebuild the jar if it is missing OR any desktop source is newer than it, so the
# icon always launches the latest code without a manual build step.
needs_build=0
[ -f "$JAR" ] || needs_build=1
if [ -f "$JAR" ] && [ -n "$(find apps/desktop-javafx/src -type f \( -name '*.kt' -o -name '*.java' \) -newer "$JAR" -print -quit 2>/dev/null)" ]; then
  needs_build=1
fi
if [ "$needs_build" = 1 ]; then
  command -v notify-send >/dev/null 2>&1 && notify-send "Jarvis" "Building desktop app…" || true
  mvn -q -o -pl apps/desktop-javafx -am -DskipTests -Dspotless.check.skip=true package >>"$LOG" 2>&1 || \
  mvn -q -pl apps/desktop-javafx -am -DskipTests -Dspotless.check.skip=true package >>"$LOG" 2>&1
fi

# Integrity guard: refuse to launch a missing/half-written jar (e.g. a build that
# failed or was interrupted) — a truncated jar is exactly what produces the
# NoClassDefFoundError crashes. `unzip -t`/`-l` confirms a complete zip container.
if [ ! -f "$JAR" ] || ! unzip -l "$JAR" >/dev/null 2>&1; then
  echo "=== ABORT: jar missing or corrupt after build: $JAR ===" >>"$LOG"
  command -v notify-send >/dev/null 2>&1 && \
    notify-send -u critical "Jarvis — ошибка" "Сборка десктопа не удалась (лог: $LOG)" || true
  exit 1
fi

echo "=== launch $(date) gateway=$JARVIS_API_BASE_URL ===" >>"$LOG"
exec "$JAVA" -jar "$JAR" >>"$LOG" 2>&1
