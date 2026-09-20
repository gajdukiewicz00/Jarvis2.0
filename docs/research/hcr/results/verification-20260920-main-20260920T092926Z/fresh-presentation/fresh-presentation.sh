python3 scripts/hcr/present.py example \
  --prepared "$HCR_FULL_DIR/prepared" --query q05 --memory m03
python3 scripts/hcr/present.py results --run "$HCR_FULL_DIR/run" --query q05
python3 scripts/hcr/present.py metrics --run "$HCR_FULL_DIR/run" --categories
printf 'Результаты: %s\n' "$HCR_FULL_DIR"
