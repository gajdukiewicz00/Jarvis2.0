# Integration tutorial: three modes on synthetic memories

First complete [Getting Started](GETTING_STARTED.md), keep `run-local.py` running, and open a second terminal in the repository root.

## 1. Authenticate a trusted local client

```bash
source .env.stage3
STAGE3_TOKEN="$(python3 scripts/stage3/create_service_token.py)"
STAGE3_OWNER="tutorial-$(date +%s)"
STAGE3_API=http://127.0.0.1:18093/api/v1/memory/hcr
```

The token expires in five minutes. Regenerate it if needed. Do not paste the token or `.env.stage3` into submission materials.

## 2. Create two synthetic records

```bash
curl --fail-with-body "$STAGE3_API/memories" \
  -H "X-Service-Token: $STAGE3_TOKEN" -H "X-User-Id: $STAGE3_OWNER" \
  -H 'Content-Type: application/json' \
  -d '{"memory_id":"tutorial-key","text":"Запасной ключ от мастерской лежит в зелёной коробке на верхней полке шкафа."}'
curl --fail-with-body "$STAGE3_API/memories" \
  -H "X-Service-Token: $STAGE3_TOKEN" -H "X-User-Id: $STAGE3_OWNER" \
  -H 'Content-Type: application/json' \
  -d '{"memory_id":"tutorial-choir","text":"Репетиция школьного хора состоится в четверг вечером в большом зале."}'
```

Expect 201 with ID, original text and `version: 1`. This step calls the real LLM and E5 and persists the representations. In a small local model environment, generation can take tens of seconds.

## 3. Call Semantic, Classification and Hybrid

```bash
for STAGE3_MODE in semantic classification hybrid; do
  curl --fail-with-body "$STAGE3_API/search" \
    -H "X-Service-Token: $STAGE3_TOKEN" -H "X-User-Id: $STAGE3_OWNER" \
    -H 'Content-Type: application/json' \
    -d "{\"query\":\"Где находится запасной ключ от мастерской?\",\"mode\":\"$STAGE3_MODE\",\"top_k\":5}"
done
```

Expect 200. Check that `results` is an array of at most five unique IDs, ranks start at 1, and each hit returns the original source text. The spare-key record should rank first for this example; model output and similarity values can vary. Semantic/Classification scores are cosine maxima; Hybrid scores use RRF and are on a different scale.

## 4. Read, update and reject a stale update

```bash
curl --fail-with-body "$STAGE3_API/memories/tutorial-key" \
  -H "X-Service-Token: $STAGE3_TOKEN" -H "X-User-Id: $STAGE3_OWNER"
curl --fail-with-body -X PUT "$STAGE3_API/memories/tutorial-key" \
  -H "X-Service-Token: $STAGE3_TOKEN" -H "X-User-Id: $STAGE3_OWNER" \
  -H 'Content-Type: application/json' \
  -d '{"text":"Запасной ключ от мастерской теперь хранится в синей коробке.","version":1}'
```

The update returns version 2 and regenerates all representations atomically. Repeating that same update with version 1 returns 409 `VERSION_CONFLICT`. Queries after the successful commit use the new representations.

## 5. Check validation and isolation

```bash
curl -i "$STAGE3_API/search" \
  -H "X-Service-Token: $STAGE3_TOKEN" -H "X-User-Id: $STAGE3_OWNER" \
  -H 'Content-Type: application/json' -d '{"query":"","mode":"semantic"}'
curl -i "$STAGE3_API/memories/tutorial-key" \
  -H "X-Service-Token: $STAGE3_TOKEN" -H "X-User-Id: ${STAGE3_OWNER}-different"
curl -i "$STAGE3_API/memories/tutorial-key" -H "X-User-Id: $STAGE3_OWNER"
```

Expect 400 `INVALID_REQUEST`, 404 `MEMORY_NOT_FOUND`, and an authentication rejection (normally 403), respectively. The service token is trusted delegation authority; possession of it is not the end-user authorization model.

## 6. Run the executable tutorial with schema assertions

```bash
.venv-hcr/bin/python scripts/stage3/smoke_api.py \
  --output "target/stage3/tutorial-$(date +%s).json"
```

This creates a fresh synthetic owner, validates successful/error bodies against OpenAPI schemas and saves exact requests/responses without authentication headers. This is the same script used for the preserved live evidence. Automated integration tests additionally use real PostgreSQL/pgvector, deterministic model fixtures and all 45 frozen query/mode combinations; they are not presented as live LLM generation.
