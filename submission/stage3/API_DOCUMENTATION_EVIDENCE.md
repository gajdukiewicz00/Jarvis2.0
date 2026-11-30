# API documentation evidence

The checked-in [openapi.json](openapi.json) is OpenAPI **3.0.3**, covering exactly four implemented operations:

| Operation | Purpose |
|---|---|
| `POST /api/v1/memory/hcr/memories` | Store an original record, its chunks and three classifications |
| `GET /api/v1/memory/hcr/memories/{id}` | Read the owner's source record and version |
| `PUT /api/v1/memory/hcr/memories/{id}` | Atomically replace text and representations using the expected version |
| `POST /api/v1/memory/hcr/search` | Select `semantic`, `classification` or `hybrid`, with `query` and optional `top_k` |

The specification includes models, field constraints, parameters, security headers, examples for all modes, successful responses and errors (400, authentication rejection, 404, 409, 502, 503 and applicable framework method/media-type errors). Owners come from the authenticated principal. The internal service token authorizes trusted delegation; an unsigned owner header does not authenticate a caller.

```bash
.venv-stage3/bin/python scripts/stage3/validate_openapi.py
```

Actual output: `PASS: OpenAPI 3.0.3; 4 operations; 26 validated examples; controller routes match`. See [validation log](TEST_RESULTS/openapi-validation.txt). The script uses `openapi-spec-validator`, checks examples against dereferenced JSON schemas and compares method/path declarations with the controller. Real response schemas are additionally asserted by the live smoke script. Static route matching is not presented as runtime verification.

The developer-facing format is [structured Markdown](API_REFERENCE.md), meeting the requested Swagger UI **or** structured Markdown option. No hosted Swagger UI or `/swagger-ui` URL is claimed. Developers may import the JSON into an OpenAPI-compatible viewer. All documents are readable from the repository branch or a local clone.

After [Getting Started](GETTING_STARTED.md), follow the [integration tutorial](INTEGRATION_TUTORIAL.md). Its curl commands create two synthetic records, call all modes, read/update a source and check validation/ownership errors. Its executable form is:

```bash
source .env.stage3
.venv-hcr/bin/python scripts/stage3/smoke_api.py --output target/stage3/live-api-smoke.json
```

Use a new filename on repeat runs. [Final live evidence](TEST_RESULTS/live-api-smoke-final.json) contains actual requests/responses from ten calls using the real database and pinned models. [Environment evidence](TEST_RESULTS/live-environment.json) records model identifiers and persisted synthetic representations. No JWT or local signing secret is included.

For example, using the tutorial's token and owner:

```bash
curl --fail-with-body http://127.0.0.1:18093/api/v1/memory/hcr/search \
  -H "X-Service-Token: $STAGE3_TOKEN" -H "X-User-Id: $STAGE3_OWNER" \
  -H 'Content-Type: application/json' \
  -d '{"query":"Где находится запасной ключ от мастерской?","mode":"hybrid","top_k":5}'
```

The recorded Hybrid response returns `tutorial-key` first with original text and score `0.03278688524590164`. Semantic and Classification returned that ID first with approximately `0.871496268` and `0.905405408`. These are recorded examples, not universal expected similarity values.
