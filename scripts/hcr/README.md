# HCR: исследовательский адаптер Jarvis

HCR — рабочее обозначение поиска по трём свободным смысловым описаниям
памяти и запроса. Реализованы Semantic, Classification и Hybrid.
Прототип использует компоненты Jarvis, но не подключён к production API.

Обновление Stage 3 (26 ноября 2026): исторический CLI и сохранённые эксперименты
остаются прежними. Для тех же трёх алгоритмов добавлена интеграция в существующий
Java `memory-service`: [API, тесты и материалы экспертизы](../../submission/stage3/README.md).
Совпадение ранжирования проверяется на всех 45 сохранённых комбинациях запрос/режим.

Начать с [обзора исследования](../../docs/research/hcr/README.md).
Проверенные команды короткого SQL-показа, новой подготовки и офлайн-резерва
даны последовательно в [demo-guide.md](../../docs/research/hcr/demo-guide.md).
[Основной отчёт](../../docs/research/hcr/final-report.md) содержит результаты,
[архитектура](../../docs/research/hcr/architecture.md) — границы адаптера,
[материалы защиты](../../docs/research/hcr/defense-notes.md) — объяснения и ответы.

## Устройство каталога

| Файл | Назначение |
| --- | --- |
| [run.py](run.py) | CLI: freeze, prepare, evaluate, recompute, smoke |
| [adapter.py](adapter.py) | Прямой вызов Python Embedder, Java bridge и экспериментальный pgvector store |
| [JarvisBridge.java](JarvisBridge.java) | Существующие Java ChunkingService и LlmClient; JSON schema в экспериментальном transport |
| [classification.py](classification.py) | Ровно три непустых различных описания; строгая проверка и диагностика |
| [ranking.py](ranking.py), [metrics.py](metrics.py) | Агрегация, RRF, метрики по уникальным memory_id |
| [schema.sql](schema.sql) | Изолированные таблицы исходного текста, chunks и классификаций |
| [present.py](present.py) | Просмотр сохранённых примеров, выдач и таблиц без изменения данных |
| [setup.sh](setup.sh), [build-bridge.sh](build-bridge.sh) | Подготовка зависимостей, экспериментальной БД и Java bridge |
| [benchmark.json](benchmark.json), [prompts.json](prompts.json), [protocol.json](protocol.json) | Исходные данные и параметры; воспроизведение v2 использует frozen-копии |

## Поисковый контракт

Semantic берёт максимум cosine по chunks каждой записи; Classification —
по всем девяти парам описаний. Агрегация по memory_id предшествует LIMIT,
порог обеих ветвей — 0,5, кандидатов — до 10. Hybrid использует равные
веса RRF: `1/(60+rank)`, ранги от 1. Итог — top5 уникальных записей;
равные scores разрешаются по ID. Все ветви используют E5 small, 384 координаты.

Это контролируемое семантическое ядро. Lexical fallback, notes fusion,
recency, pinned и token budget рабочего поиска в эксперимент не входят.
Контекст возвращается из исходного текста по найденному memory_id.

## Зависимости по сценарию

| Сценарий | Необходимое окружение |
| --- | --- |
| Офлайн-пересчёт | Python 3 и сохранённые benchmark/rankings |
| SQL replay | Python с psycopg, PostgreSQL/pgvector, frozen и prepared; модели не вызываются |
| Новая подготовка и smoke | Также Java bridge, закреплённая E5 и локальный Ollama с точным model digest |
| Полный setup | Docker, uv, Python, JDK 21+, Maven; доступ к открытым зависимостям и уже доступная локальная LLM |

В проверенном окружении используется `.venv-hcr`, БД
`127.0.0.1:15432/hcr_experiment`, контейнер `jarvis-hcr-pgvector`.
Точные версии и digest находятся в
[frozen-v2](../../docs/research/hcr/results/frozen-v2/protocol.json) и
[отчёте runtime-проверки](../../docs/research/hcr/verification-report.md).
Повторный setup готового окружения проверен; чистая установка на другом
компьютере не проверялась. Генерация выполняется локально.

## Минимальная офлайн-проверка

Из корня репозитория; БД, модели и Java для этого блока не требуются:

```bash
set -euo pipefail
test -f scripts/hcr/run.py
HCR_CHECK_DIR="$(mktemp -d /tmp/jarvis-hcr-check.XXXXXX)"
python3 scripts/hcr/run.py recompute \
  --benchmark docs/research/hcr/results/frozen-v2/benchmark.json \
  --rankings docs/research/hcr/results/run-v2/rankings.json \
  --out "$HCR_CHECK_DIR/metrics.json"
python3 scripts/hcr/present.py metrics --run "$HCR_CHECK_DIR" --categories
```

Ожидаемый Hit@1: Semantic `1.0000`, Classification `0.6667`, Hybrid
`0.8000`. Это пересчёт сохранённых выдач; новый SQL-поиск запускается
командой `evaluate` из [короткого сценария](../../docs/research/hcr/demo-guide.md).

Для сверки сохранённых метрик отдельной реализацией формул:

```bash
python3 scripts/hcr/verify_saved_results.py
```

Только стандартная библиотека Python 3.10+; проверяются три набора
генераций, шесть исторических replay и контрольные суммы. Это не новый поиск.

## Артефакты и защита результата

[frozen-v2](../../docs/research/hcr/results/frozen-v2/manifest.json)
содержит контрольные суммы входов и исходников.
[prepared-v2](../../docs/research/hcr/results/prepared-v2/prepared-manifest.json)
фиксирует тексты, chunks, ответы генератора, классификации и embeddings.
[run-v2](../../docs/research/hcr/results/run-v2/run.json) связывает их с
кандидатами, выдачами, контекстом и метриками.

Эти каталоги уже заполнены. Не повторяйте freeze или prepare с их именами;
в руководстве используются новые каталоги и схемы. CLI проверяет hashes
и запрещает неявную перезапись outputs. DSN ограничен loopback и БД
`hcr_*`, схемы — безопасным префиксом `hcr_`. Исходные ответы модели не
исправляются вручную, подмена модели при несовпадении digest недопустима.

SQL replay повторяет поиск по прежним представлениям; новая prepare
вызывает модели заново. Temperature=0 без явно переданного seed не
гарантирует идентичные тексты. Точная история v1/v2, одинаковых prompts,
добавления JSON schema и новых генераций 19/20 сентября вынесена в
[историю экспериментов](../../docs/research/hcr/experiment-history.md).

39 Python-тестов, включая 5 с реальной БД, и 46 Java-тестов памяти
подтверждены [сохранёнными журналами](../../docs/research/hcr/verification-report.md).
Это проверки адаптера и отдельных компонентов; они не заменяют запуск
полного HTTP/Spring pipeline. `elapsed_ms` в rankings измеряет cached
SQL/RRF без генерации, embeddings, вставки и чтения исходного контекста.
