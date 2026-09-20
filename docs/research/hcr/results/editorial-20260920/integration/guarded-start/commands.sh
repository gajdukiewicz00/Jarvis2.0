cd /home/kwaqa/Jarvis/Jarvis2.0
bash <<'SH'
set -euo pipefail
HCR_IMAGE='pgvector/pgvector@sha256:ccc6e83d6e35e931dc7c5def2022729d5a6c370318d099181995567ff1fb4d6b'
test "$(docker inspect --format '{{index .Config.Labels "org.jarvis.purpose"}}' jarvis-hcr-pgvector)" = hcr-synthetic-experiment
test "$(docker inspect --format '{{.Image}}' jarvis-hcr-pgvector)" = "$(docker image inspect --format '{{.Id}}' "$HCR_IMAGE")"
docker start jarvis-hcr-pgvector
for HCR_ATTEMPT in $(seq 1 30); do
  if docker exec jarvis-hcr-pgvector pg_isready -U hcr -d hcr_experiment; then
    break
  fi
  sleep 1
done
docker exec jarvis-hcr-pgvector pg_isready -U hcr -d hcr_experiment
SH
