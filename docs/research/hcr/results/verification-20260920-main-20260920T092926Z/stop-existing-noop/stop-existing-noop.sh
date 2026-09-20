if [ "${HCR_CREATED_CONTAINER:-}" = jarvis-hcr-pgvector ]; then
  if [ "$(docker inspect --format '{{index .Config.Labels "org.jarvis.purpose"}}' jarvis-hcr-pgvector)" = hcr-synthetic-experiment ]; then
    docker stop jarvis-hcr-pgvector
  fi
else
  printf 'Контейнер существовал до сессии; оставляем его запущенным.\n'
fi
