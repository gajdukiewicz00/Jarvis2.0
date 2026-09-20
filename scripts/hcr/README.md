# HCR: воспроизводимый исследовательский прототип

Три режима: Semantic — контролируемое семантическое ядро существующего
Jarvis; Classification — максимум cosine по девяти парам трёх свободных
описаний запроса и записи; Hybrid — equal-weight RRF двух top10,
`1/(60+rank)`, затем top5. `memory_id` уникальны, max выполняется до LIMIT,
равенства разрешаются по ID. Все ветви используют E5 small 384 и threshold 0.5.

Рабочий `/memory/search` дополнительно использует lexical fallback, notes,
RRF и token budget. Они исключены из всех экспериментальных режимов.
Подробнее: [аудит](../../docs/research/hcr/audit-components.md),
[промежуточный отчёт](../../docs/research/hcr/intermediate-report.md),
[итоговый отчёт](../../docs/research/hcr/final-report.md).
Порядок показа с живым SQL, полный технический сценарий и offline-резерв:
[demo-guide](../../docs/research/hcr/demo-guide.md).

## Артефакты

- `benchmark.json`: 20 синтетических memories, 15 размеченных questions.
- `prompts.json`, `protocol.json`: зафиксированные до оценки параметры.
- `schema.sql`: экспериментальные таблицы messages, chunks, mapping и classifications.
- `adapter.py`: существующий Python Embedder и настоящий pgvector;
  `JarvisBridge.java`: существующие Java ChunkingService и LlmClient.
- `classification.py`: строгий JSON, ровно три непустых разных описания;
  при ошибке — диагностика, без ремонта ответа и замены модели.
- `ranking.py`, `metrics.py`, `run.py`: ranking/RRF, метрики и CLI.
- `present.py`: чтение примеров, выдач и метрик для демонстрации без
  изменения файлов и алгоритмов.
- `../../docs/research/hcr/results/frozen-v2/`: immutable snapshots,
  SHA-256 manifest, git HEAD плюс hashes фактического рабочего кода,
  версии Python/Java/Ollama/PostgreSQL/pgvector и digest моделей.
- `../../docs/research/hcr/results/prepared-v2/`: исходные ответы модели,
  классификации, vectors, chunks и query embeddings; 20+15 JSON-файлов.
- `../../docs/research/hcr/results/run-v2/`: исходные top10 candidates,
  top5 результатов, исходный контекст, времена/ошибки и метрики.

`frozen-v1/` и `prepared-v1/` сохранены как диагностическая подготовка:
модель выдала невалидный JSON до первого retrieval. В v2 добавлена явная
JSON schema в transport существующего клиента. Сохранённые `prompts.json`
в frozen-v1 и frozen-v2 побайтово одинаковы; прежнее описание изменения
экранирования промптов между этими версиями не подтверждается артефактами
и исправлено при документальной сверке 2026-09-19. Независимая повторная
сверка 2026-09-20 подтвердила одинаковый SHA-256
`5365808b5705b483178af9f08b50a52a4bbccc7335b9d0bbe18b9328cf31fd7e`.
Поисковые параметры и benchmark не менялись;
все 35 объектов подготовлены заново. Причина и старые исходники:
`docs/research/hcr/results/diagnostic-v1.md`.

Пользовательские данные и production-сервисы не изменяются. DSN допускает
только loopback и БД `hcr_*`; схемы тоже имеют префикс `hcr_`. Тестовая БД
использует публичные экспериментальные credentials из protocol.json.

## Быстро пересчитать метрики без моделей и БД

Из корня репозитория; нужен только Python 3:

```bash
python3 scripts/hcr/run.py recompute \
  --benchmark docs/research/hcr/results/frozen-v2/benchmark.json \
  --rankings docs/research/hcr/results/run-v2/rankings.json \
  --out /tmp/hcr-metrics-recomputed.json
```

Выберите другой output path, если файл уже существует: CLI сохраняет
свидетельства и запрещает их неявную перезапись.

## Повторить retrieval с сохранёнными представлениями

Предпосылки полного setup: Docker, `uv`, Python 3, JDK21+, Maven, локальный
Ollama на 11434 с `qwen3-coder:30b-16k` и digest из protocol.json. Setup
скачивает открытые зависимости, pinned E5 snapshot и pgvector image;
платные API отсутствуют. На этой машине всё подготовлено и проверено.
Для чистого SQL replay сама модель генерации не вызывается: достаточно
установленного psycopg и запущенной экспериментальной БД.

В уже подготовленном окружении этого репозитория:

```bash
HCR_REPEAT="$(date +%Y%m%d_%H%M%S_%N)_$$"
.venv-hcr/bin/python scripts/hcr/run.py evaluate \
  --frozen docs/research/hcr/results/frozen-v2 \
  --prepared docs/research/hcr/results/prepared-v2 \
  --schema "hcr_replay_${HCR_REPEAT}" \
  --out "/tmp/jarvis-hcr-${HCR_REPEAT}"
```

Результаты создаются в новой схеме, embeddings и классификации не
перегенерируются. Стабильные IDs/ranks/scores и метрики должны повториться;
измерения времени и timestamp будут другими. Frozen checksums блокируют
использование изменённых кода, корпуса, промптов или представлений.

Для отдельной чистой машины можно подготовить **только SQL replay**, без
Ollama, E5 и Java. Следующие команды предполагают свободный порт15432 и
отсутствие контейнера с указанным именем; существующий экспериментальный
контейнер повторно создавать не нужно.

```bash
uv venv .venv-hcr-replay --python python3
uv pip install --python .venv-hcr-replay/bin/python 'psycopg[binary]==3.2.12'
docker run -d --name jarvis-hcr-pgvector \
  --label org.jarvis.purpose=hcr-synthetic-experiment \
  -p 127.0.0.1:15432:5432 \
  -e POSTGRES_USER=hcr -e POSTGRES_PASSWORD=hcr_local_only \
  -e POSTGRES_DB=hcr_experiment \
  pgvector/pgvector@sha256:ccc6e83d6e35e931dc7c5def2022729d5a6c370318d099181995567ff1fb4d6b
docker exec jarvis-hcr-pgvector pg_isready -U hcr -d hcr_experiment
```

После готовности БД выполните `evaluate` из предыдущего блока, заменив
интерпретатор на `.venv-hcr-replay/bin/python`. Полный `setup.sh` нужен
для подготовки новых embeddings/классификаций и проверяет наличие LLM;
его не требуется запускать для cached SQL replay.

## Полная последовательность, использованная для основного прогона

Эти output paths уже заполнены. Для нового самостоятельного эксперимента
выберите новые имена, сохраните прежние артефакты и опишите причину новой
версии; не меняйте параметры после просмотра результатов ради улучшения.

```bash
bash scripts/hcr/setup.sh
HCR_TEST_DSN=postgresql://hcr:hcr_local_only@127.0.0.1:15432/hcr_experiment \
  .venv-hcr/bin/python -m unittest discover -s scripts/hcr -p 'test_*.py' -v
.venv-hcr/bin/python scripts/hcr/run.py smoke \
  --schema hcr_smoke_v2 --out docs/research/hcr/results/smoke-v2.json
python3 scripts/hcr/run.py freeze \
  --smoke docs/research/hcr/results/smoke-v2.json \
  --out docs/research/hcr/results/frozen-v2
.venv-hcr/bin/python scripts/hcr/run.py prepare \
  --frozen docs/research/hcr/results/frozen-v2 \
  --out docs/research/hcr/results/prepared-v2
.venv-hcr/bin/python scripts/hcr/run.py evaluate \
  --frozen docs/research/hcr/results/frozen-v2 \
  --prepared docs/research/hcr/results/prepared-v2 \
  --schema hcr_final_v2 --out docs/research/hcr/results/run-v2
```

`prepare` получает отдельные memory/query inputs без gold, вызывает модель
для каждой записи независимо, сначала готовит memories, затем queries.
При повторе использует защищённый checksums кэш. Ошибки генерации сохраняет
как diagnostic; итоговая оценка начинается только после подготовки всех
35 объектов. Никаких результатов retrieval при разработке benchmark и
настройке промптов не использовалось.

Для новой генерации по прежнему протоколу используйте `prepare` с новым
output directory, затем `evaluate` с новой схемой. Temperature0 не даёт
гарантии побитовой идентичности на другом backend/hardware; клиент не
отправляет seed. Имя и digest локальной LLM проверяются, автоматической
подмены/загрузки другой модели нет. Новая машина должна иметь именно
зафиксированный локальный model artifact; сохранённые vectors позволяют
повторить основное сравнение без него.

## Область проверки и ограничения

39 Python-тестов, включая пять с настоящим pgvector; дополнительно
46 существующих Java-тестов памяти. Команды/вывод сохранены в
`docs/research/hcr/results/checks/`. Smoke использует независимые от
benchmark примеры и настоящие модели.

Это экспериментальный модуль, не подключённый к production retrieval API.
Он повторно использует production chunker/embedding/generation components,
но сохранение и retrieval выполняет в изолированных SQL-таблицах.
HTTP ingress, authentication, async ingest, Obsidian и формирование ответа
ассистентом не входят в экспериментальный smoke.

Пилот мал: 20 коротких записей, три вопроса на категорию. Отрицательные и
нейтральные результаты допустимы; универсальное преимущество HCR не
предполагается. Runtime latency в rankings — только cached-vector SQL/RRF,
без генерации, embedding, вставок и загрузки исходного контекста. Стоимость
подготовки классификаций сохранена отдельно в prepared JSON.

Контейнер `jarvis-hcr-pgvector` оставлен для воспроизведения. Он существовал
до повторной проверки 2026-09-19; эта проверка не даёт основания останавливать
его или локальный Ollama. Условная остановка контейнера, созданного именно
в текущей сессии, описана в [demo-guide](../../docs/research/hcr/demo-guide.md).
