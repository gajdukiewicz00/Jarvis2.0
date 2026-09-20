set -euo pipefail
cd /home/kwaqa/Jarvis/Jarvis2.0
HCR_OFFLINE_DIR="$(mktemp -d /tmp/jarvis-hcr-offline.XXXXXX)"
python3 scripts/hcr/present.py example \
  --prepared docs/research/hcr/results/prepared-v2 --query q05 --memory m03
python3 scripts/hcr/present.py results \
  --run docs/research/hcr/results/run-v2 --query q05
python3 scripts/hcr/run.py recompute \
  --benchmark docs/research/hcr/results/frozen-v2/benchmark.json \
  --rankings docs/research/hcr/results/run-v2/rankings.json \
  --out "$HCR_OFFLINE_DIR/metrics.json"
python3 scripts/hcr/present.py metrics --run "$HCR_OFFLINE_DIR" --categories
printf 'Новый offline-пересчёт: %s\n' "$HCR_OFFLINE_DIR/metrics.json"
