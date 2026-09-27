# Runtime-проверка HCR — 20 сентября 2026

**Исторический результат на 20 сентября: короткая демонстрация с настоящим
SQL retrieval выполнена.** Проверены 85 тестов без пропусков, офлайн-пересчёт,
повтор поиска в новой схеме, smoke с настоящими моделями и одна новая
полная генерация. Независимая арифметическая проверка подтвердила оба
прогона. Это журнал проверки указанной даты, а не текущая диагностика
окружения. Редактура и новые проверки документов 27 сентября описаны
в [editorial-review.md](editorial-review.md); инструкция — [demo-guide.md](demo-guide.md).

Команды и технические проверки ниже выполнялись AI-агентами. Лично
выполненная автором демонстрация описана отдельно в
[основном отчёте](final-report.md); эти журналы не приписываются автору.

Проверен исследовательский адаптер, переиспользующий production-компоненты
`ChunkingService`, `Embedder`, `LlmClient`. Работающий HTTP/Spring API Jarvis,
его авторизация, Kafka ingestion и production-данные не проверялись.
Результат не является заключением о готовности всего Jarvis к production.

## Сохранность и изменения

Перед работой прочитаны применимые правила, проверен git status. Сохранены
[исходные hashes 333 пользовательских файлов](results/verification-20260920-main-20260920T092926Z/initial-state.json),
[git status](results/verification-20260920-main-20260920T092926Z/git-status-before.txt) и patch отслеживаемых изменений.
Исходные HCR-материалы дополнительно скопированы в
`/tmp/hcr-before-20260920T092926Z.tar.gz`; его hash записан в
[backup.json](results/verification-20260920-main-20260920T092926Z/backup.json). Прежний verification-report сохранён
[отдельно](results/verification-20260920-main-20260920T092926Z/verification-report-before.md), свидетельства 19 сентября сохранены.

Все 86 файлов `frozen-v1/v2`, `prepared-v1/v2`, `run-v2`, все 37 исходников
из frozen-v2 manifest и 61 пользовательский файл вне HCR сохранены побайтно.
Итоговая сверка: [final-integrity.json](results/verification-20260920-main-20260920T092926Z/final-integrity.json).
Новые запуски получили отдельные каталоги и схемы. Удаления данных, push,
публикации, отправки преподавателю и подключения платных API не было.

Замечание об истории промптов **подтверждено повторно**. Оба сохранённых
`prompts.json` одинаковы; SHA-256:

`5365808b5705b483178af9f08b50a52a4bbccc7335b9d0bbe18b9328cf31fd7e`.

К началу проверки 20 сентября README, final-report и diagnostic-v1 содержали
исправление от 19 сентября. Тогда добавлена явная отметка повторной
проверки. Изменение экранирования между v1/v2 не подтверждается; другой
момент изменения не придуман. Добавление JSON schema подтверждено protocol
и экспериментальным transport Java. Protocol также меняет версию, имя
схемы и пояснение response_format. Замороженные файлы не редактировались.

До правок проверен manifest: из Markdown в нём только `benchmark-review.md`,
он не менялся. Ошибок вычисления, требующих исправленной версии протокола,
не обнаружено. Обновлены только незамороженные документы и новые
свидетельства. Существующий `present.py` использован без изменений.
В demo-guide исправлен порядок полного сценария: setup выполняется до
проверки `.venv-hcr`, добавлены точные команды тестов, таблица и новые evidence.

## Окружение и устранённая проблема запуска

Первоначальная проверка реально получила `Connection refused` на 15432:
существующий экспериментальный контейнер был остановлен. После сверки
label `hcr-synthetic-experiment` и закреплённого digest образа выполнен
`docker start jarvis-hcr-pgvector`; `pg_isready` подтвердил доступность.
Ошибка и её устранение сохранены в `01-environment.*` и
`01b-start-experimental-db.*` в [runtime-журнале](results/verification-20260920-runtime/verification-summary.json).

Подтверждены Python 3.10.20 в `.venv-hcr`, Java 21.0.12, Maven 3.8.7,
Docker 29.4.1, PostgreSQL 16.15, pgvector 0.8.6, Ollama 0.33.1.
БД: `127.0.0.1:15432/hcr_experiment`. Embedding:
`intfloat/multilingual-e5-small`, revision
`614241f622f53c4eeff9890bdc4f31cfecc418b3`, 384 координаты.
Локальный генератор `qwen3-coder:30b-16k`, digest
`e97f2035e1a9b0f93f8a5440ddda8b037a7cf2f1efd7f3434e803d006261103e`.
Все необходимые зависимости доступны: missing required dependencies = `[]`.
[Полная проверка окружения](results/verification-20260920-runtime/environment.json),
[98 проверенных Java JAR hashes](results/verification-20260920-runtime/java-dependency-integrity.json).

`bash scripts/hcr/setup.sh` выполнен, exit=0. Это проверка готового локального
окружения, не установка с нуля на другом компьютере.

## Тесты и точные команды

Из корня репозитория выполнено:

```bash
HCR_TEST_DSN=postgresql://hcr:hcr_local_only@127.0.0.1:15432/hcr_experiment \
  .venv-hcr/bin/python -m unittest discover -s scripts/hcr -p 'test_*.py' -v
mvn -pl apps/memory-service -am \
  -Dtest=ChunkingServiceTest,ChunkingServiceForceSplitTest,MemoryIngestServiceTest,MemoryIngestServiceTransactionTest,EmbeddingClientTest,MemoryServiceTest,MemoryServicePrivacyTest,ReciprocalRankFusionTest \
  -Dsurefire.failIfNoSpecifiedTests=false test
```

| Проверка | Результат |
| --- | --- |
| Python prototype | 39 tests, failures/errors/skipped=0 |
| Включённые реальные PostgreSQL-тесты | 5; агрегация до LIMIT, девять пар, ties, сохранение исходного текста, проверки записи |
| Java memory | 46 tests в 8 suites, failures/errors/skipped=0, BUILD SUCCESS |
| Smoke с моделями | PASS |
| Не запущенные проверки | Полный HTTP/Spring API и весь reactor вне согласованного scope; они не засчитаны как успешные |

[Сводка тестов](results/verification-20260920-runtime/test-counts-and-recompute.json),
[Python log](results/verification-20260920-runtime/02-prototype-tests.stderr.txt),
[Java log](results/verification-20260920-runtime/03-java-tests.stdout.txt). Maven XML скопированы в
`results/verification-20260920-runtime/java-test-reports/`. Для всех runtime-команд рядом сохранены
`*.command.json` с полными argv, cwd, временем и exit code, stdout/stderr.

## Реализация и независимый пересчёт

[Ревью кода и методологии](results/verification-20260920-review/review.md) подтверждает:

- В messages генератора передаётся только одна запись или один запрос;
  gold, категория и противоположная сторона не передаются. Это свойство
  dataflow, не запрет чтения файлов на уровне ОС.
- Единица выдачи — уникальный memory_id. Semantic агрегирует chunks через
  максимум до LIMIT. Classification берёт максимум cosine всех 3×3 пар
  до ограничения кандидатов.
- Hybrid использует равные веса RRF, константу 60, ранги от 1, до 10 кандидатов
  каждой ветви. Ties разрешаются по memory_id; SQL использует collation C.
- Метрики учитывают несколько релевантных записей. Error/missing rows
  получают нули и остаются в знаменателе: 15 в целом, 3 в каждой категории.
- Все сохранённые исходные тексты, входы и контексты соответствуют ID.

Отдельные stdlib-скрипты не импортируют исследуемые ranking/metrics/adapter:
[исходный пересчёт](results/verification-20260920-review/independent_check.py),
[пересчёт новой генерации](results/verification-20260920-review/independent_fresh_check.py).
Оба завершились PASS. **Для каждого прогона** проверены 3000 cosine-пар,
300 кандидатов, 75 результатов RRF, 225 контекстов и 567 численных метрик
по вопросам, категориям и в целом. Проверены также признаки полноты
составных вопросов. Ранжирование совпало; max отклонения cosine
`1.68e-7` при допуске `2e-6`, RRF `6.94e-18`, метрик `1.11e-16`
при допуске `1e-12`. Использованы собственные dot/norm и точные дроби.
[Baseline JSON](results/verification-20260920-review/independent_check.json),
[fresh JSON](results/verification-20260920-review/independent_fresh_check.json).

## Повтор retrieval по сохранённым представлениям

Офлайн-пересчёт исходных rankings выполнен без БД/моделей на Python 3.10.20:
[метрики](results/verification-20260920-runtime/recomputed-metrics.json) полностью равны исходным.
Системный Python 3.12 даёт только разницу `1.11e-16` в Classification Recall@1;
это арифметика float, не изменение качества или найденных записей.

Затем выполнен новый SQL replay в схеме `hcr_verify20260920_cached_0932`:
[cached-replay/run.json](results/verification-20260920-runtime/cached-replay/run.json).
**Все 45 выдач точно совпали** с run-v2: top5 и кандидаты, IDs, порядок,
scores, исходные контексты, ошибки и все метрики. Ошибок 0.
[Сравнение каждого вопроса](results/verification-20260920-runtime/cached-comparison.json).

Среднее время Semantic/Classification/Hybrid: 0.374 / 0.851 / 1.238 мс;
в исходном run-v2: 0.395 / 0.887 / 1.297 мс. Эти однопроходные замеры
охватывают только cached SQL, для Hybrid также fusion. Генерация,
embeddings, загрузка данных и чтение контекста исключены. Времена и
timestamps закономерно различаются и не рассматриваются как расхождение
качества или замер полной задержки пользовательского запроса.

## Smoke и ровно одна новая генерация

[Независимый smoke](results/verification-20260920-runtime/smoke.json) использовал две отдельные
синтетические записи вне benchmark: настоящий Java chunker → настоящие
E5 embeddings → pgvector → memory_id `smoke01` → точный исходный текст.
Все три режима поставили `smoke01` первым. Время сценария 21.786 с,
wall time процесса 22.383 с. Это сквозная проверка адаптера.

Выполнена **одна** новая подготовка 20 записей и 15 запросов по прежнему
frozen-v2, без cache hits, generation diagnostics, ручных классификаций
или подбора лучшего прогона. Wall time 36.421 с; сумма времени LLM-вызовов
30.978 с. Затем выполнены 45 поисков, ошибок 0.
[Новый prepared manifest](results/verification-20260920-runtime/fresh-prepared/prepared-manifest.json),
[новый run](results/verification-20260920-runtime/fresh-run/run.json),
[метрики с пятью категориями](results/verification-20260920-runtime/fresh-run/metrics.json),
[полное сравнение](results/verification-20260920-runtime/fresh-comparison.json).

Все 35 semantic vectors совпали побайтно. Из 35 наборов классификаций
26 изменились, 9 совпали; classification vectors совпали у 8 объектов.
У m07 текст тот же, но 332 координаты отличаются максимум на `3.73e-8`.
Причина конкретного численного расхождения отдельно не устанавливалась.
Температура 0, прежние prompts/digest/параметры не обеспечили тождественную
новую генерацию; клиент не передаёт seed. Ollama version не изменилась.
Это наблюдаемая вариативность одного повтора, без причинного вывода о backend.

Каждая тройка ниже — **Hit / Recall / MRR**, усреднение по 15 вопросам:

| Метод | k | Исходный и cached replay | Новая генерация 20.09 |
| --- | ---: | --- | --- |
| semantic | 1 | 1.0000 / 0.8889 / 1.0000 | 1.0000 / 0.8889 / 1.0000 |
| semantic | 3 | 1.0000 / 1.0000 / 1.0000 | 1.0000 / 1.0000 / 1.0000 |
| semantic | 5 | 1.0000 / 1.0000 / 1.0000 | 1.0000 / 1.0000 / 1.0000 |
| classification | 1 | 0.6667 / 0.5556 / 0.6667 | 0.5333 / 0.4222 / 0.5333 |
| classification | 3 | 0.8667 / 0.7889 / 0.7556 | 0.7333 / 0.6778 / 0.6111 |
| classification | 5 | 0.8667 / 0.8667 / 0.7556 | 0.8667 / 0.8111 / 0.6444 |
| hybrid | 1 | 0.8000 / 0.6889 / 0.8000 | 0.6667 / 0.5556 / 0.6667 |
| hybrid | 3 | 0.9333 / 0.9111 / 0.8556 | 1.0000 / 0.9778 / 0.8222 |
| hybrid | 5 | 0.9333 / 0.9333 / 0.8556 | 1.0000 / 1.0000 / 0.8222 |

Semantic остался лучшим. У новой генерации Hit@1 Classification/Hybrid
снизился; Hybrid нашёл все нужные записи при k=5, но его первые позиции
хуже Semantic. Отрицательный результат не заменяли улучшенным вариантом.

Показательный **основной** пример q05: классификации трактуют приложение
«Атлас» как книгу; m03 первый в Semantic и отсутствует в top5 двух других
режимов. В новой генерации q05 уже получил описания разработки ПО,
выпуска продукта и оптимизации процессов; m03 стал четвёртым в Classification
и вторым в Hybrid. Короткая демонстрация честно использует исходный cached
набор и не обещает повторения той же модельной ошибки при новой генерации.

## Проверка инструкции главным агентом

После runtime-проверки другой агент **извлёк Bash-блоки из версии
demo-guide на 20 сентября и выполнил их без изменения команд**:

- Защищённый запуск существующей БД и весь короткий сценарий — exit=0.
  [Исполненный сценарий](results/verification-20260920-main-20260920T092926Z/short-demo/short-demo.sh),
  [stdout](results/verification-20260920-main-20260920T092926Z/short-demo/stdout.txt),
  [новые rankings](results/verification-20260920-main-20260920T092926Z/short-demo/artifacts/replay/rankings.json),
  [validation](results/verification-20260920-main-20260920T092926Z/short-demo/validation.json).
  Ещё раз совпали все 45 выдач и все метрики; это живой SQL, не просмотр
  старого результата. Временный каталог `/tmp/jarvis-hcr-demo.ZnOzqE`
  скопирован в evidence, поэтому доказательства не зависят от `/tmp`.
- Полный preflight из инструкции — exit=0:
  [вывод](results/verification-20260920-main-20260920T092926Z/environment/stdout.txt).
- Офлайн-резерв — exit=0, новые метрики совпали с допуском 1e-12:
  [validation](results/verification-20260920-main-20260920T092926Z/offline/validation.json).
- Дополнительный q13 и просмотр свежих classifications/rankings/category
  metrics — exit=0: [q13](results/verification-20260920-main-20260920T092926Z/q13/stdout.txt),
  [fresh presentation](results/verification-20260920-main-20260920T092926Z/fresh-presentation/stdout.txt).
- Условная остановка проверена в ветви существующего контейнера: exit=0,
  сервис оставлен работающим. Ветка реальной остановки не выполнялась,
  потому что контейнер существовал до проверки.

Все 13 Bash-блоков прошли `bash -n`. Команды setup, тестов, smoke,
prepare/evaluate полного сценария выполнены runtime-агентом с сохранёнными
argv и результатами. Полный текст инструкции вторично от начала до конца
не запускался: ещё одну генерацию ради оболочки команд не выполняли.
Короткий сценарий действительно воспроизведён целиком и готов к показу;
5–7 минут — время объяснения, не длительность SQL.

## Ограничения и границы воспроизводимости

- 20 коротких синтетических записей, 15 вопросов, по 3 на категорию — пилот.
  Ceiling Semantic и отсутствие серии повторов не позволяют делать общий
  статистический вывод или объявлять классификации всегда вредными.
- JSON schema контролирует структуру, но не смысл описаний. Качество
  генерации конечного ответа ассистента не оценивалось.
- Ошибки retrieval не исчезают из знаменателя. Однако сбой setup/cache или
  чтения контекста вне retrieval try может прервать весь runner до записи
  rankings. Это граница обработки сбоев по коду; в завершённых прогонах
  такой ошибки не было. Прерванный запуск нельзя выдавать за успешный batch.
- Источники/данные охвачены manifest, Java зависимости отдельно проверены.
  Автоматический verifier bridge проверяет sources, но не live JAR/class
  bytes; Java bridge пересобран setup. Python wheel hashes, hashes каждого
  файла весов моделей, бинарники ОС/интерпретаторов/драйверов не полностью
  закреплены. Модели фиксируются HF revision и reported Ollama digest,
  packages — версиями. [Подробное покрытие](results/verification-20260920-review/dependency-coverage.json).
- Чистая установка на другой машине, конфликт порта, аварийный останов БД
  во время запроса и работающий API не проверялись. Недостающих обязательных
  зависимостей на текущей машине нет. В demo-guide предусмотрены честные
  действия при недоступной БД, модели, venv и нарушении checksum.

По завершении проверки 20 сентября экспериментальный контейнер и Ollama
были оставлены работающими; это не утверждение об их текущем состоянии.
Новые синтетические схемы сохранены; старые экспериментальные и production
данные не менялись. Использование AI-агентов явно раскрыто в инструкции;
оно не представлено как ручное написание всего кода студентом.
