set -euo pipefail
test -f scripts/hcr/run.py
HCR_DEMO_ID="$(date +%Y%m%d_%H%M%S_%N)_$$"
HCR_DEMO_DIR="$(mktemp -d /tmp/jarvis-hcr-demo.XXXXXX)"
python3 scripts/hcr/present.py example \
  --prepared docs/research/hcr/results/prepared-v2 \
  --query q05 --memory m03
.venv-hcr/bin/python scripts/hcr/run.py evaluate \
  --frozen docs/research/hcr/results/frozen-v2 \
  --prepared docs/research/hcr/results/prepared-v2 \
  --schema "hcr_demo_${HCR_DEMO_ID}" \
  --out "$HCR_DEMO_DIR/replay" > "$HCR_DEMO_DIR/evaluate.log" 2>&1
python3 scripts/hcr/present.py results \
  --run "$HCR_DEMO_DIR/replay" --query q05
python3 scripts/hcr/present.py results \
  --run "$HCR_DEMO_DIR/replay" --query q13
python3 scripts/hcr/present.py metrics --run "$HCR_DEMO_DIR/replay" --categories
printf 'Результаты: %s\n' "$HCR_DEMO_DIR"
