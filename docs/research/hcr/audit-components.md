# Аудит компонентов памяти и границ прототипа HCR

Исходная карта составлена 17.09.2026 для commit
`5f75641b3656b736ac41292bdfa1f4768eb3302c`; описание повторно сверено
с исходниками 27.09.2026. Здесь разделены существующая система Jarvis
и фактически реализованный экспериментальный адаптер. Это аудит кода,
а не проверка работающего production API.

## Основной результат аудита

Путь «сообщения → chunks → embeddings → PostgreSQL/pgvector → retrieval → контекст» существует. Это не единый поиск по объектам с `memory_id`: разговоры хранятся через UUID сообщений и chunks, а отдельные заметки имеют строковый `memory_id`. Публичный `/memory/search` уже объединяет несколько механизмов, поэтому его нельзя без оговорки назвать чистым Semantic baseline.

Для сравнения трёх исследовательских режимов подходит выделенное **семантическое ядро существующего поиска**: тот же chunker, E5 query/passage embeddings и cosine в pgvector; точная агрегация по исходной записи, без lexical fallback, заметок, pinned, recency и обрезки token budget. Это контролируемая экспериментальная адаптация существующего ядра, не неизменённый production endpoint. Каждая синтетическая запись загружается отдельно, поэтому источник каждого chunk однозначен.

Сохранённые проверки 20 сентября подтверждают **46 Java-тестов без
failures/errors/skipped** и отдельный smoke с настоящими моделями в адаптере.
Ссылки и границы этих свидетельств приведены ниже. При сверке документации
27 сентября Java-тесты, smoke и генерация повторно не запускались.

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

В прототипе добавлены [изолированная схема](../../../scripts/hcr/schema.sql)
и mapping `hcr_memory.memory_id → conversation_message.id`. Одна запись
соответствует одному сообщению, классификации ссылаются на тот же
`memory_id`. В [PgVectorStore](../../../scripts/hcr/adapter.py) topK
ограничивается после `max(similarity)` по записи. В экспериментальной схеме
нет ANN-индекса: используется точный cosine-поиск по всем 20 записям.

Параллельный store `memory_notes` (миграции V5, V9, V10) хранит `memory_id TEXT PK`, title/body/summary, vector(384), privacy, status, scope, content_hash, TTL и pinned. `MemoryNoteService.writeWithOutcome` также зеркалирует заметки в Obsidian. **Этот путь нельзя запускать с дефолтным vault в эксперименте**: он изменяет пользовательское хранилище и выполняет dedup/upsert. Изолированный эксперимент выбирает разговорный путь без заметок.

## Дополнительные production-сигналы

1. При пустом semantic результате `MemoryService.buildLexicalFallbackResponse` ищет chunks и session summaries по словам/подстрокам и topic aliases. Добавляет recency `0.1/(1+days)`; summary получает topic boost до 0.35. Это отдельный алгоритм, а не cosine.
2. `MemoryNoteService.searchHybrid` объединяет semantic и keyword выдачи через existing `ReciprocalRankFusion`. Semantic notes используют distance ≤0.75 и `pinned DESC` перед cosine. Keyword использует `LIKE %полный запрос%`, `pinned DESC`, `createdAt DESC`. Исключается `DELETED`, затем применяется privacy.
3. `MemoryService.mergeWithNotes` ещё раз применяет RRF к conversation chunks и заметкам. UUID заметки синтетический; настоящий ID передаётся как `sourceId`.
4. `ReciprocalRankFusion.fuseWithScores` уже реализует `1/(60+rank)`, но разрешает равенства порядком первого появления. В HCR формула реализована отдельно в [ranking.py](../../../scripts/hcr/ranking.py), а равные scores сортируются по `memory_id`. Production RRF-класс адаптер не вызывает.
5. `LlmService` и `TokenBudgetManager` дополнительно ограничивают контекст; это не часть retrieval-метрик.

В эксперименте эти дополнительные сигналы отсутствуют во всех режимах.
Сходство не округляется перед сортировкой, равенства разрешаются по
`memory_id`. Semantic и Classification дают **до 10** уникальных кандидатов
после порога `score ≥ 0,5`; Hybrid объединяет их через RRF и возвращает
top5. Параметры зафиксированы в [frozen-v2/protocol.json](results/frozen-v2/protocol.json).
Одинаковый числовой порог не доказывает одинаковой строгости отбора для
исходных текстов и коротких классификаций; распределения score отдельно не калибровались.

## Обнаруженные проблемы и влияние

| Приоритет | Наблюдение по исходникам | Влияние / решение для пилота |
| --- | --- | --- |
| Граница baseline | `/memory/search` смешивает cosine, lexical, summaries, notes и RRF | Выделено контролируемое семантическое ядро; endpoint не использован как baseline. |
| Идентичность | API возвращает chunk UUID, а все chunks одного batch получают все source UUID | В адаптере одна память = одно сообщение; сохранён mapping и возврат исходного текста. |
| Агрегация | Chunk limit применяется до агрегации уникальных памятей; стабильный tie-break отсутствует | Изолированный SQL агрегирует max до limit и сортирует по ID. |
| Условная потеря содержания | `ChunkingService.chunkText` оставляет одно предложение >500 символов целиком; `forceSplit` тогда не достигается, worker режет до512 | Проверенный корпус содержит по одному короткому chunk на запись; перенос результата на длинные документы не проверен. |
| Производственная privacy-проблема | Lexical fallback не вызывает `privacyAllowed`; recency может дать положительный score без лексического совпадения | Не вызывается в изолированном synthetic baseline. Отдельный production fix вне текущей задачи. |
| Производственная несогласованность notes | `MemoryEmbeddingClient.embed` всегда шлёт `passage`, включая query в `semanticNoteHits` | Note-store не используется. Адаптер напрямую вызывает Python Embedder с `query` для запросов; Java `EmbeddingClient` остаётся за границей этого пути. |
| Недостаточная валидация embeddings | `EmbeddingClient.embedBatch` проверяет наличие массива, но не cardinality/dimension/finite; ingest индексирует ответ по chunk index | Адаптер проверяет число векторов, dim=384, конечность координат и ненулевую норму; при ошибке подготовка прерывается. |
| Ограничения воспроизводимости | Python зависимости частично диапазонные, имя модели не фиксирует revision; cache — LRU, TTL config фактически не используется | Manifest фиксирует версии, E5 revision и digest генератора; embeddings сохранены. Время SQL/RRF не является end-to-end latency. |

Обнаруженные production-проблемы не исправлялись в рамках аудита: экспериментальная изоляция исключает эти пути. Это не заключение о полной production readiness.

## Что фактически переиспользует адаптер

- Генерация: существующий `apps/llm-service/src/main/java/org/jarvis/llm/client/LlmClient.java`, метод `chat`, через локальный OpenAI-compatible endpoint. Клиент сам добавляет `/no_think` последнему user message. `LlmService`, который читает/сохраняет память и добавляет профиль, не вызывается.
- Chunking: существующий `ChunkingService`; [Java bridge](../../../scripts/hcr/JarvisBridge.java) компилирует и вызывает этот класс и `LlmClient` непосредственно из исходников.
- Embeddings: прямой импорт существующего Python `Embedder`; одинаковые E5-модель и query/passage-префиксы для Semantic и Classification. Java `EmbeddingClient` и HTTP embedding-service здесь не вызываются.
- Persistence: отдельная экспериментальная схема с исходными записями, chunk mapping и ровно тремя classification rows на memory ID. Никакой фоновой очереди, автоматического обновления или Obsidian mirror.
- Retrieval: cosine, max по всем парам query classification × memory classification, затем unique memory IDs; RRF поверх двух top10. По memory IDs возвращаются исходные тексты для контекста; сгенерированные описания остаются поисковыми представлениями.
- Экспорт: frozen corpus/prompts/config, manifest checksums, classifications, исходные выдачи, ошибки и времена. Метрики пересчитываются без генерации.

## Проверки и доступные свидетельства

Команда восьми Java-классов сохранена в [журнале запуска 20 сентября](results/verification-20260920-runtime/03-java-tests.command.json):

```bash
mvn -pl apps/memory-service -am \
  -Dtest=ChunkingServiceTest,ChunkingServiceForceSplitTest,MemoryIngestServiceTest,MemoryIngestServiceTransactionTest,EmbeddingClientTest,MemoryServiceTest,MemoryServicePrivacyTest,ReciprocalRankFusionTest \
  -Dsurefire.failIfNoSpecifiedTests=false test
```

[Вывод Maven](results/verification-20260920-runtime/03-java-tests.stdout.txt)
и [XML-отчёты](results/verification-20260920-runtime/java-test-reports/)
подтверждают 46 тестов без failures/errors/skipped. Это сохранённое
свидетельство 20 сентября, а не заявление о новом запуске при редактуре.

[Smoke 20 сентября](results/verification-20260920-runtime/smoke.json)
подтверждает цепочку адаптера: исходная запись → Java chunker → настоящие
E5-векторы → pgvector → `memory_id` → исходный текст. Генератор создаёт
классификации, три выдачи сохранены. Smoke использует две отдельные записи
вне benchmark. Он не проверяет HTTP ingress памяти, auth, Spring/JPA
транзакции, Kafka, Obsidian и генерацию конечного ответа пользователю.

Существующий [MemoryServicePgvectorIntegrationTest](../../../apps/memory-service/src/test/java/org/jarvis/memory/service/MemoryServicePgvectorIntegrationTest.java)
использует PostgreSQL через Testcontainers, но подменяет embeddings HTTP
stub. Он не включён в указанную команду из восьми классов; эта работа не
ссылается на него как на проверку качества поиска с настоящей моделью.

Карта достаточна для обоснования границ сравнения. Процент «готовности»
не вычислялся. Runtime-свидетельства и их ограничения собраны в
[verification-report.md](verification-report.md), точный путь прототипа —
в [architecture.md](architecture.md).
