# Независимое ревью HCR — 20 сентября 2026

Проверены код, данные и вычисления исходного `frozen-v2 → prepared-v2 → run-v2`. Агент ревью не запускал БД, модели, Java или Maven; ими управляет отдельный runtime-агент. Использован skill `.agents/skills/jarvis-review/SKILL.md` и его review/security/smoke инструкции. Изменены только новые файлы этого каталога. Итоги предыдущего дня были прочитаны, но арифметика и hashes заново проверены собственным кодом.

## Вывод

**Ошибок ранжирования, метрик или сопоставления контекста в исходном `run-v2` не найдено.** Переписывать frozen-протокол, эталонные ответы, представления и результаты для исправления вычислений оснований нет. Отрицательный результат Classification/Hybrid подтверждён независимо.

Сохранённые prompts v1/v2 побайтово одинаковы, SHA-256 обоих:

`5365808b5705b483178af9f08b50a52a4bbccc7335b9d0bbe18b9328cf31fd7e`

Поэтому история «между v1 и v2 исправили экранирование JSON-примера» не подтверждается артефактами. Установить момент такого исправления по этим двум файлам нельзя. В текущих документах это уже отмечено предыдущей проверкой. Подтверждено добавление `generation.response_format` типа `json_schema` в protocol v2 и его передача через экспериментальный transport существующего `LlmClient`. Остальные различия protocol JSON: версия, имя новой схемы, примечание о JSON Schema. Hash-карта sources подтверждает изменения только `JarvisBridge.java`, `adapter.py`, `protocol.json`, `run.py`, `test_adapter.py`; сама карта не устанавливает смысл каждой правки.

## Что проверено по коду

| Требование | Наблюдение |
| --- | --- |
| Отсутствие gold в генерации | `run.py:64–66` создаёт раздельные inputs; `prepare` читает memory/query inputs, `:182` передаёт один текст в `classify`; `JarvisBridge.java` создаёт только system+user messages. `LlmClient` добавляет `/no_think`, а не benchmark-контекст. |
| Граница leakage | Это изоляция данных в запросах к модели, а не OS-level запрет: процесс имеет доступ к файлам проекта; `verify_frozen` читает benchmark bytes для SHA. Gold не передаются в generation input/messages. |
| Одна запись/один запрос | У всех 35 представлений input SHA равен SHA единственного соответствующего текста; query inputs не содержат category/gold; memory inputs содержат только memory_id/text. |
| Единица выдачи | `schema.sql` связывает memory_id с исходным conversation message, классификации принадлежат memory_id. Во всех 45 выдачах IDs уникальны. |
| Semantic | `adapter.py:261–268`: MAX cosine всех chunks, GROUP BY memory_id, затем threshold 0.5, стабильная сортировка и LIMIT. |
| Classification | `adapter.py:276–283`: CROSS JOIN трёх query-векторов и трёх описаний памяти, MAX всех девяти cosine, затем threshold/сортировка/LIMIT. |
| Hybrid | `ranking.py:28–42`, `run.py:265`: обе ветви до 10 IDs, равные веса, `1/(60+rank)`, rank начинается с 1; суммирование по memory_id, top5. |
| Равные оценки | SQL: score DESC, memory_id COLLATE C ASC; Python: (-score, memory_id). Для ASCII IDs корпуса порядок согласован. |
| Несколько релевантных | Recall считает долю всех gold IDs; Hit — хотя бы один; MRR — обратный ранг первого релевантного в top-k. Все full-set/feasibility поля тоже пересчитаны. |
| Ошибки в знаменателе | `metrics.py:175–194` проходит все 15 planned queries для каждого режима. Missing/error получают пустую выдачу и нулевые значения; denominator остаётся 15, в категории 3. Эти сценарии явно покрыты `test_metrics.py`. |
| Контекст | `original_text` получает исходную conversation_message через mapping memory_id. Все 225 сохранённых контекстов совпадают с benchmark text и с порядком IDs. |
| Время | В `run.py:253–272` измеряются cached SQL-операции и fusion; generation, embeddings, insertion и загрузка context исключены. Это явно записано в run.json. Полную latency пользовательского запроса такие числа не измеряют. |
| Замороженные файлы | 37 sources и 8 frozen inputs совпадают с v2 manifest; 36 prepared-manifest members, 35 ledger entries и оба run outputs совпадают с SHA. |

### Граница обработки ошибок

Утверждение о denominator относится к записям retrieval/evaluator: SQL-исключение превращается в error row, hybrid также получает error. Оно не означает, что runner сохраняет полный отчёт при любом сбое инфраструктуры. Ошибка setup, загрузки cache или `store.original_text` (в `run.py:272`, вне retrieval try) может аварийно завершить весь запуск до записи rankings. Это наблюдение по коду, не воспроизведённая ошибка исходного run-v2: его 45 строк полны, ошибок нет, все контексты совпали. Для smoke также необходима доступность всех внешних зависимостей. Frozen-код ради расширения диагностики не менялся.

### Граница production

Адаптер действительно использует production `ChunkingService`, Python `Embedder`, `LlmClient`. Java bridge компилирует их из проверенных исходников, не использует старые Boot application classes. Короткий текст получает fallback, аналогичный `MemoryIngestService`, но сам Spring ingest service не вызывается.

SQL, memory mapping, experimental classification и Python RRF принадлежат прототипу. Он не вызывает HTTP `/memory/ingest`/`/memory/search`, Spring security/JPA, production `EmbeddingClient` HTTP, note fusion, lexical fallback, recency/pinned и token-budget assembly. Тесты этих production-компонентов и smoke адаптера — разные свидетельства; ни одно не заменяет проверку работающего API.

## Выполненный независимый пересчёт

Из корня репозитория фактически выполнено:

```bash
python3 docs/research/hcr/results/verification-20260920-review/independent_check.py
```

Результат: **PASS**. Файлы: [independent_check.py](independent_check.py), [independent_check.json](independent_check.json).

Checker импортирует только stdlib. Ни `ranking`, ни `metrics`, ни `adapter` не импортируются. Cosine вычислен через dot/norm с `math.fsum`; RRF и метрики вычислены точными дробями `Fraction`. Собственные known-answer проверки включают ортогональные/противоположные векторы, partial Recall/MRR, нулевой вклад ошибки, RRF ties и отсутствие кандидата в одной ветви. Окружение Python 3.12.3.

| Проверка | Результат |
| --- | --- |
| SHA | 118 сравнений v2 и 8 frozen-v1; повторная сверка в конце |
| Входы и embeddings | 35 объектов; 140 действительных ненулевых L2-нормированных векторов по 384 координаты |
| Cosine | 3000 пар: 300 Semantic и 2700 Classification |
| Кандидаты | Все 300 Semantic/Classification top10 IDs и ranks совпали |
| Cosine scores | max абсолютное расхождение `1.6809048741794896e-7`, меньше допуска `2e-6` |
| RRF | Все 75 IDs/ranks; max отличие от точной rational суммы `6.938893903907228e-18` |
| Контексты | Все 225 текстов совпали по ID и содержанию |
| Метрики | Все 567 значений per-query/category/overall; max отличие `1.1102230246251565e-16`, допуск `1e-12` |
| Составные вопросы | Все full-set/feasibility значения совпали |

Незначительные различия floating-point scores объясняются float32 pgvector и double-precision суммированием; порядок не изменился. Для метрик сравниваются точные математические дроби и сохранённые float macro averages; Classification Recall@1 математически равен `5/9`.

Для повторного запуска checker нужен новый output path: `--output` указывает новый файл; он отказывается перезаписывать существующий результат.

## Подтверждённые результаты

| Режим | k | Hit | Recall | MRR |
| --- | ---: | ---: | ---: | ---: |
| Semantic | 1 | 1.000000 | 0.888889 | 1.000000 |
| Semantic | 3 | 1.000000 | 1.000000 | 1.000000 |
| Semantic | 5 | 1.000000 | 1.000000 | 1.000000 |
| Classification | 1 | 0.666667 | 0.555556 | 0.666667 |
| Classification | 3 | 0.866667 | 0.788889 | 0.755556 |
| Classification | 5 | 0.866667 | 0.866667 | 0.755556 |
| Hybrid | 1 | 0.800000 | 0.688889 | 0.800000 |
| Hybrid | 3 | 0.933333 | 0.911111 | 0.855556 |
| Hybrid | 5 | 0.933333 | 0.933333 | 0.855556 |

Проверенный пример q05: вопрос «От какой части „Атласа“ решили пока отказаться, чтобы быстрее выпустить первую версию?»; gold `m03`. Классификации запроса — «Издание книги», «Публикация», «Редактирование». Semantic возвращает `m03,m04,m15,m06,m17`; Classification `m07,m11,m18,m09,m08`; Hybrid `m07,m04,m15,m08,m17`. Неверная издательская трактовка отсутствует в вопросе и уводит поиск; нужной m03 нет в top5 Classification/Hybrid. Этот пример сохранён без ручного ремонта и не доказывает, что классификации всегда вредны.

## Покрытие зависимостей и воспроизводимость

Отдельно проверены текущий `target/hcr/java/build-manifest.json` и фактические JAR-файлы: source map, dependency map и Java version совпали с `frozen-v2/java-build.json`; **98/98 dependency SHA совпали**, включая Lombok. Свидетельство: [dependency-coverage.json](dependency-coverage.json).

Следующие границы нельзя называть полностью проверенными одним frozen manifest:

- Python requirements фиксируют версии, runtime.json хранит pip freeze, но hashes wheel-файлов и текущих установленных package bytes не закреплены. Наличие/версии окружения проверяет runtime-агент.
- Java dependency SHA сохранены в frozen java-build и независимо проверены здесь. Но обычный `_verify_bridge_sources` автоматически проверяет только sources, а не hashes фактически загружаемых JAR или `.class`. Сами compiled class hashes в freeze не записаны; нужен rebuild из сохранённых sources.
- HF embedding snapshot фиксирован revision; Ollama generator проверяет name и reported digest. Каждый фактический файл весов не включён в frozen file hashes; это не полная content-level аттестация модели.
- Docker image фиксирован digest, PostgreSQL/pgvector версии записаны. Бинарники Python/Java/Ollama/OS, native libraries, GPU drivers и состояние оборудования не покрыты полными hashes. Они могут влиять на вычисления и новую генерацию.
- Production HTTP controllers, `MemoryService`, `MemoryIngestService`, `EmbeddingClient`, wiring и production RRF не включены в HCR source manifest, потому что этот adapter их не исполняет. Их отсутствие не является недостающей runtime-зависимостью adapter; оно ограничивает выводы о production.
- Из документации в source manifest входит только `docs/research/hcr/benchmark-review.md`. `README.md`, `final-report.md`, `diagnostic-v1.md`, demo/verification guides не заморожены. Presentation helper `present.py` также не входит в старый manifest и не вызывается ranking/evaluation runner.

Исследование небольшое: 20 синтетических записей, 15 вопросов, по 3 на категорию. Semantic имеет ceiling Hit@1, но не идеальный Recall@1 для составных вопросов. Нет нового независимого большого набора, confidence intervals и серии генераций для оценки вариативности. Отрицательный результат относится к этому пилоту и зафиксированным условиям; он не позволяет универсально опровергнуть гипотезу.

Это ревью не заявляет о свежей генерации, SQL replay, запуске tests или проверке API. Их фактические результаты и команды должны быть взяты из новых runtime-свидетельств, а не из этого арифметического checker.

## Дополнение: независимая проверка новой генерации

После завершения runtime-агентом отдельного `verification-20260920-runtime/fresh-prepared → fresh-run` повторён тот же арифметический audit. БД и модели ревьюер не запускал. Исходный checker сохранён: отдельный `independent_fresh_check.py` отличается только путями prepared/run. Его выход — `independent_fresh_check.json`.

Фактически исполнено из корня:

```bash
python3 docs/research/hcr/results/verification-20260920-review/independent_fresh_check.py
```

**PASS**: дополнительно проверены 3000 cosine, 300 branch-кандидатов, 75 RRF результатов, 225 контекстов и 567 значений метрик. Максимальные численные отклонения совпали с baseline audit и находятся в заданных допусках. Все input/prompt hashes и source/frozen/prepared/run seals совпали.

| Режим | k | Hit | Recall | MRR |
| --- | ---: | ---: | ---: | ---: |
| semantic | 1 | 1.000000 | 0.888889 | 1.000000 |
| semantic | 3 | 1.000000 | 1.000000 | 1.000000 |
| semantic | 5 | 1.000000 | 1.000000 | 1.000000 |
| classification | 1 | 0.533333 | 0.422222 | 0.533333 |
| classification | 3 | 0.733333 | 0.677778 | 0.611111 |
| classification | 5 | 0.866667 | 0.811111 | 0.644444 |
| hybrid | 1 | 0.666667 | 0.555556 | 0.666667 |
| hybrid | 3 | 1.000000 | 0.977778 | 0.822222 |
| hybrid | 5 | 1.000000 | 1.000000 | 0.822222 |

И новая генерация сохраняет отрицательный вывод относительно Semantic. Результаты новой генерации не заменяют исходный run-v2. Различия описаний при temperature=0 допустимы: seed не закреплён; это одиночный повтор, без отбора лучшего результата. Причина конкретной вариации генератора этим арифметическим audit не устанавливалась.
