# Промежуточный отчёт: аудит и подготовка baseline

Дата: 2026-09-17. Этап A, до оценочного benchmark.

Проверен фактический путь `MemoryIngestService.ingest` →
`ChunkingService.chunkConversation` → `EmbeddingClient.embedBatch` /
Python `Embedder` → `conversation_message` + `memory_chunk vector(384)` →
`MemoryChunkRepository.findSimilarWithDistance` → `MemoryService` →
`MemoryClient.searchContext` и prompt LLM. Подробные пути и методы:
[audit-components.md](audit-components.md).

Проблемы: production `/memory/search` смешивает cosine, lexical fallback,
заметки и RRF; chunk UUID не равен memory ID; каждый chunk ссылается на весь
ingest batch; ограничение результатов применяется до агрегации по записи.
Длинное предложение может превысить chunk limit, после чего embedding worker
обрежет текст на 512 символах. Также обнаружены отдельные проблемы privacy
lexical fallback и passage-префикса запросов note-store. Эти production пути
не участвуют в исследовательском сравнении и здесь не исправлялись.

Baseline — **контролируемое семантическое ядро существующего поиска**:
существующий Java chunker, multilingual-e5-small (384), query/passage prefixes,
cosine pgvector, threshold 0.5; max по chunks одной записи до top10,
стабильная сортировка по memory_id. Это явно описанная адаптация, а не
неизменённый production endpoint. Все три метода используют одну изоляцию,
точный поиск и одинаковые правила идентичности записей. Исходный текст
возвращается через mapping к conversation_message.

Точки подключения: пакетная генерация через существующий `LlmClient.chat`,
embeddings через существующий Python `Embedder`, таблица
`hcr_classification(memory_id, classification_index, description, embedding)`;
Classification max по девяти парам; Hybrid RRF двух top10 с константой 60.
Прототип находится в `scripts/hcr/`, работает только с синтетическим корпусом
в отдельном Docker PostgreSQL/pgvector, БД `hcr_experiment`.

На этом этапе AI-агентами выполнены 46 существующих unit-тестов памяти без ошибок; пять
проверок max/RRF; 16 проверок метрик; source-compiled Java bridge с реальной
локальной генерацией Qwen3-Coder-30B. Подготовлены 20 записей/15 вопросов;
эталоны сверены другим AI-агентом с исходными текстами до retrieval.
Это не заявление о ручной проверке каждого эталона автором работы.

Обновление до фиксации протокола: **baseline готов**. Сквозной smoke
исследовательского адаптера успешно выполнен в схеме `hcr_smoke_v1`:
две независимые от benchmark записи
сохранены, настоящий Java chunker создал chunks, E5 построил векторы 384,
PostgreSQL сохранил их и вернул ожидаемый `smoke01` на первом месте. Mapping
восстановил исходный текст полностью. Настоящие классификации также сохранены,
Classification и Hybrid вернули ожидаемую запись первой. Время сценария
6.461 секунды (прогретая локальная LLM). Подробное свидетельство:
[results/smoke-v1.json](results/smoke-v1.json).

Это проверка адаптера с реальными переиспользуемыми компонентами и БД.
HTTP/Spring API, authentication, Kafka ingestion и генерация конечного
ответа ассистента в этот smoke не входят.

Запуск: `.venv-hcr/bin/python scripts/hcr/run.py smoke --schema hcr_smoke_v1
--out docs/research/hcr/results/smoke-v1.json`. Для повторения нужны новые имя
схемы и output path: сохранённые свидетельства не перезаписываются.

Изоляция: localhost:15432, PostgreSQL 16.15, pgvector 0.8.6; генерация через
локальный Ollama 0.33.1 / Qwen3-Coder-30B Q4_K_M, embeddings E5 small с
закреплённой ревизией. Генерация выполнялась локально; пользовательские
memories и Obsidian не использовались. На указанном этапе блокеров для
продолжения не было.

До первого оценочного retrieval добавлена техническая версия 2 протокола:
подготовка v1 обнаружила невалидный JSON модели. Диагностика сохранена,
структура генерации ограничена явной JSON schema, corpus/gold/search
не изменены. Повторный [smoke-v2](results/smoke-v2.json) прошёл за 5.619 с;
39 тестов прототипа, включая пять настоящих PostgreSQL-проверок, прошли.
Подробнее: [diagnostic-v1.md](results/diagnostic-v1.md).
