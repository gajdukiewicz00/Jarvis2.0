# Аудит компонентов памяти перед экспериментом HCR

Дата: 2026-09-17. Исходный commit: `5f75641b3656b736ac41292bdfa1f4768eb3302c`.
Проверены текущие исходники, а не только описание развёрнутой системы. Изменённые пользователем файлы desktop и audit не затрагивались.

## Короткий промежуточный результат

Путь «сообщения → chunks → embeddings → PostgreSQL/pgvector → retrieval → контекст» существует. Это не единый поиск по объектам с `memory_id`: разговоры хранятся через UUID сообщений и chunks, а отдельные заметки имеют строковый `memory_id`. Публичный `/memory/search` уже объединяет несколько механизмов, поэтому его нельзя без оговорки назвать чистым Semantic baseline.

Для сравнения трёх исследовательских режимов подходит выделенное **семантическое ядро существующего поиска**: тот же chunker, E5 query/passage embeddings и cosine в pgvector; точная агрегация по исходной записи, без lexical fallback, заметок, pinned, recency и обрезки token budget. Это контролируемая экспериментальная адаптация существующего ядра, не неизменённый production endpoint. Каждая синтетическая запись загружается отдельно, поэтому источник каждого chunk однозначен.

Запущены восемь существующих классов unit-тестов: **46 тестов, 0 failures, 0 errors, 0 skipped**. На момент составления этой карты новый сквозной запуск с настоящими embeddings ещё выполняется отдельным экспериментальным адаптером. Unit-тесты не являются доказательством готовности real-model baseline; результат smoke должен быть приложен отдельно до benchmark.

## Карта реализации

Все Java-пути ниже относительно корня репозитория.

| Этап | Фактическая точка | Поведение |
| --- | --- | --- |
| Вход | `apps/memory-service/src/main/java/org/jarvis/memory/controller/MemoryController.java`: `ingest`, `ingestAsync`, `search` | Базы `/memory` и `/api/v1/memory`. `userId` берётся из authenticated principal, не из тела запроса. Синхронный ingest возвращает счётчик, не UUID. |
| Сохранение | `.../service/MemoryIngestService.java`: `ingest` | Транзакционно сохраняет `ConversationMessage`, затем при `createChunks=true` вызывает `createChunks`. Ошибка embedding откатывает сообщения. |
| Chunking | `.../service/ChunkingService.java`: `chunkConversation`, `chunkText` | Сообщения получают маркер роли (`user: ...`), соединяются пробелом, делятся по предложениям. Defaults: 500 символов, overlap 50, min 100. Ingest сохраняет один fallback chunk для короткой непустой записи. |
| Embeddings | `.../service/EmbeddingClient.java`: `embedBatch`, `embed` | `/embed` с `input_type=passage` при записи; `/embed/single` с `input_type=query` при поиске. Timeout 30000 ms. |
| Модель | `apps/embedding-service-py/app/embedder.py`: `Embedder.load`, `embed_batch`, `embed_single` | `SentenceTransformer`, default `intfloat/multilingual-e5-small`, нормализация вектора, E5-префиксы `passage: ` / `query: `. 384 измерения. Текст обрезается до 512 **символов**, до добавления префикса. |
| Хранение | `.../entity/ConversationMessage.java`, `MemoryChunk.java`; миграции V1, V2, V8 | Сырые сообщения отдельно от chunks; `source_message_ids UUID[]`; `embedding vector(384)`; приватность chunk по умолчанию `private`. |
| Semantic retrieval | `.../repository/MemoryChunkRepository.java`: `findSimilarWithDistance` | Фильтр `userId`, embedding not null, cosine distance ≤ `1-minSimilarity`; сортировка distance, pageable limit. |
| Production orchestration | `.../service/MemoryService.java`: `search`, `buildSemanticResponse`, `includeNotes` | По умолчанию topK=5, minSimilarity=0.5, maxTokens=600. Privacy после SQL limit, similarity округлена до 3 знаков, token estimate `chars/4`; контекст соединяется `\n---\n`. |
| Исходный контекст | `.../repository/ConversationMessageRepository.java` и `ConversationMessage.content` | Исходный полный текст доступен через UUID из `source_message_ids`. Сам API выдаёт `chunk.id`, `chunkText`, не исходный memory ID. |
| LLM caller | `apps/llm-service/src/main/java/org/jarvis/llm/client/MemoryClient.java`: `searchContext`, `ingestAsync` | `/memory/search` вызывается до ответа; пара user/assistant сохраняется асинхронно после генерации. Клиент передаёт service JWT и user header. |
| Формирование prompt | `apps/llm-service/src/main/java/org/jarvis/llm/service/LlmService.java`, `TokenBudgetManager.java` | `contextText` оборачивается как недоверенные данные через `untrustedTextGuard.wrap("memory", ...)`; затем ограничивается отдельным token budget и включается в system prompt. |

Здесь `...` в таблице означает `apps/memory-service/src/main/java/org/jarvis/memory`.

## Схема и идентичность записи

`conversation_message`: `id UUID PK`, `user_id`, `session_id`, `role`, `content`, `created_at`, `metadata JSONB`.

`memory_chunk`: `id UUID PK`, `user_id`, `source_message_ids UUID[] NOT NULL`, `chunk_text`, `embedding vector(384)`, `created_at`, `metadata JSONB`, `privacy`. Миграция V2 создаёт IVFFlat cosine index с `lists=100`; массив источников не имеет внешних ключей на каждый элемент. В каждом chunk лежат **все UUID сообщений ingest-батча**, а не точное подмножество сообщений данного chunk.

Для benchmark необходима отдельная таблица/схема с явным `memory_id`, mapping к одному исходному сообщению и `memory_id` в классификациях. Ограничивать topK нужно после `max(similarity)` по записи. Для 20 записей целесообразен точный просмотр всех кандидатов, чтобы поведение малого IVFFlat индекса не смешивалось с проверяемой гипотезой.

Параллельный store `memory_notes` (миграции V5, V9, V10) хранит `memory_id TEXT PK`, title/body/summary, vector(384), privacy, status, scope, content_hash, TTL и pinned. `MemoryNoteService.writeWithOutcome` также зеркалирует заметки в Obsidian. **Этот путь нельзя запускать с дефолтным vault в эксперименте**: он изменяет пользовательское хранилище и выполняет dedup/upsert. Изолированный эксперимент выбирает разговорный путь без заметок.

## Дополнительные production-сигналы

1. При пустом semantic результате `MemoryService.buildLexicalFallbackResponse` ищет chunks и session summaries по словам/подстрокам и topic aliases. Добавляет recency `0.1/(1+days)`; summary получает topic boost до 0.35. Это отдельный алгоритм, а не cosine.
2. `MemoryNoteService.searchHybrid` объединяет semantic и keyword выдачи через existing `ReciprocalRankFusion`. Semantic notes используют distance ≤0.75 и `pinned DESC` перед cosine. Keyword использует `LIKE %полный запрос%`, `pinned DESC`, `createdAt DESC`. Исключается `DELETED`, затем применяется privacy.
3. `MemoryService.mergeWithNotes` ещё раз применяет RRF к conversation chunks и заметкам. UUID заметки синтетический; настоящий ID передаётся как `sourceId`.
4. `ReciprocalRankFusion.fuseWithScores` уже реализует `1/(60+rank)`, но разрешает равенства порядком первого появления. Для HCR нужна дополнительная сортировка равных scores по `memory_id`.
5. `LlmService` и `TokenBudgetManager` дополнительно ограничивают контекст; это не часть retrieval-метрик.

В эксперименте эти сигналы отключены для всех методов. Сходство не округляется перед сортировкой, равенства разрешаются `memory_id`, Semantic и Classification дают по 10 уникальных кандидатов для Hybrid RRF. Минимальное similarity и окончательные параметры должны быть зафиксированы протоколом до первого оценочного запуска.

## Обнаруженные проблемы и влияние

| Приоритет | Наблюдение по исходникам | Влияние / решение для пилота |
| --- | --- | --- |
| Блокер методологии | `/memory/search` смешивает cosine, lexical, summaries, notes и RRF | Явно выделить контролируемое semantic ядро, не называть весь endpoint baseline. |
| Блокер идентичности | API возвращает chunk UUID, а все chunks одного batch получают все source UUID | Одна синтетическая память = один ingest; сохранять mapping и получать исходный текст по нему. |
| Блокер topK-контракта | Chunk limit применяется до агрегации уникальных памятей; стабильный tie-break отсутствует | Изолированный SQL/адаптер агрегирует max до limit и сортирует по ID. |
| Условная потеря содержания | `ChunkingService.chunkText` оставляет одно предложение >500 символов целиком; `forceSplit` тогда не достигается, worker режет до512 | Зафиксировать ограничения корпуса и проверить длины; не утверждать покрытие длинных документов. Если корпус превышает предел — исправить до freeze одинаково для всех методов. |
| Производственная privacy-проблема | Lexical fallback не вызывает `privacyAllowed`; recency может дать положительный score без лексического совпадения | Не вызывается в изолированном synthetic baseline. Отдельный production fix вне текущей задачи. |
| Производственная несогласованность notes | `MemoryEmbeddingClient.embed` всегда шлёт `passage`, включая query в `semanticNoteHits` | Не использовать note-store query path в эксперименте; основной `EmbeddingClient.embed` корректно использует `query`. |
| Недостаточная валидация embeddings | `EmbeddingClient.embedBatch` проверяет наличие массива, но не cardinality/dimension/finite; ingest индексирует ответ по chunk index | Адаптер должен проверять count=числу входов, dim=384, finite и ненулевую норму; ошибка должна прерывать индексирование, без fallback. |
| Ограничения воспроизводимости | Python зависимости частично диапазонные, имя модели не фиксирует revision; cache — LRU, TTL config фактически не используется | Manifest фиксирует реальные versions/model revision или artifact hash; embeddings сохраняются; latency описывает кэш. |

Обнаруженные production-проблемы не исправлялись в рамках аудита: экспериментальная изоляция исключает эти пути. Это не заключение о полной production readiness.

## Подключение HCR без расширения архитектуры

- Генерация: существующий `apps/llm-service/src/main/java/org/jarvis/llm/client/LlmClient.java`, метод `chat`, через локальный OpenAI-compatible endpoint. Клиент сам добавляет `/no_think` последнему user message. Не вызывать `LlmService`, поскольку тот сам читает/сохраняет память и добавляет профиль пользователя.
- Chunking: существующий `ChunkingService`; один bridge может компилировать этот класс и `LlmClient` непосредственно из актуальных исходников.
- Embeddings: основной `EmbeddingClient` и существующий Python `Embedder`; одинаковая модель и query/passage convention для Semantic и Classification.
- Persistence: отдельная экспериментальная схема с исходными записями, chunk mapping и ровно тремя classification rows на memory ID. Никакой фоновой очереди, автоматического обновления или Obsidian mirror.
- Retrieval: cosine, max по всем парам query classification × memory classification, затем unique memory IDs; RRF поверх двух top10. По memory IDs возвращать исходные тексты, не сгенерированные описания, для контекста.
- Экспорт: frozen corpus/prompts/config, manifest checksums, classifications, исходные выдачи, ошибки и времена. Метрики пересчитываются без генерации.

## Проверки и готовность

Команда, фактически выполненная на этой ревизии:

```bash
mvn -pl apps/memory-service -am \
  -Dtest=ChunkingServiceTest,ChunkingServiceForceSplitTest,MemoryIngestServiceTest,MemoryIngestServiceTransactionTest,EmbeddingClientTest,MemoryServiceTest,MemoryServicePrivacyTest,ReciprocalRankFusionTest \
  -Dsurefire.failIfNoSpecifiedTests=false test
```

Результат: `BUILD SUCCESS`, 46 тестов, 0 failures/errors/skipped, 34.218 s. Локальный raw log: `/tmp/jarvis-hcr-audit-tests.log`; Maven XML: `apps/memory-service/target/surefire-reports/`.

Существующий `MemoryServicePgvectorIntegrationTest` исследован, но здесь не запускался: он использует настоящий PostgreSQL через Testcontainers, однако embeddings подменяет HTTP stub. Поэтому даже его успешный запуск не подтвердил бы требуемое качество real-model retrieval.

Оценка готовности аудита к выбору baseline: **100% для ограниченного перечня шести звеньев pipeline** — все шесть установлены по исходникам; это не процент production readiness. Готовность эмпирического baseline на момент карты: **не подтверждена**, пока отдельный isolated smoke не завершил save → chunk → real embedding → pgvector → memory_id → исходный контекст. Итоговый статус smoke и реальные версии моделей следует читать в промежуточном отчёте и run manifest.

Документационный drift: `docs/services/memory-service.md` не перечисляет полноценный notes/store-fusion путь; `SearchResponse` описывает retrievalMode только semantic/lexical-fallback, хотя реализация возвращает также hybrid. README-статус READY не заменяет текущую экспериментальную проверку.
