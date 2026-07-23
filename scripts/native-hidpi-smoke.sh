#!/usr/bin/env bash
# Native (real GTK Stage) HiDPI smoke on X11. Launches NativeHiDpiSmoke at 100/150/200% via
# glass.gtk.uiScale on $DISPLAY, captures one frame of the X screen with ffmpeg, and prints the
# scale/geometry JavaFX actually resolved. See ui-ux/native-hidpi-smoke.md.
set -u
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
CPFILE="${CPFILE:-/tmp/claude-1000/-home-kwaqa/4766fb1b-b7de-4945-a67f-6ab41f70ab3c/scratchpad/cp.txt}"
CP="$ROOT/apps/desktop-javafx/target/classes:$(cat "$CPFILE")"
OUT="$ROOT/ui-ux/sprint2/native"
mkdir -p "$OUT"
export DISPLAY="${DISPLAY:-:1}"
GEOM="$(xrandr 2>/dev/null | awk '/current/{print $8"x"$10}' | tr -d ',')"; GEOM="${GEOM:-3840x1080}"

for scale in 1.0 1.5 2.0; do
  case "$scale" in 1.0) pct=100;; 1.5) pct=150;; 2.0) pct=200;; esac
  log="$OUT/smoke-$pct.log"
  java -cp "$CP" -Dprism.order=sw -Dglass.gtk.uiScale="$scale" -Djarvis.smoke.holdMs=4500 \
    org.jarvis.desktop.smoke.NativeHiDpiSmokeKt > "$log" 2>&1 &
  pid=$!
  sleep 3
  ffmpeg -y -f x11grab -video_size "$GEOM" -i "$DISPLAY" -frames:v 1 "$OUT/native-$pct.png" >/dev/null 2>&1 || echo "capture failed at $pct%"
  wait "$pid" 2>/dev/null
  echo "=== scale $scale ($pct%) ==="
  grep '^SMOKE' "$log" || { echo "no SMOKE output — launch may have failed:"; tail -3 "$log"; }
done
echo "PNGs: $(ls "$OUT"/native-*.png 2>/dev/null | wc -l)"
