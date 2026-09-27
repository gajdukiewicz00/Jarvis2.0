# Демонстрация HCR в Jarvis

Здесь приведены команды для показа исследования трёх способов поиска:
Semantic, Classification и Hybrid. [Заметки для защиты](defense-notes.md)
содержат речь, план выступления, термины и ответы на вопросы.
[Итоговый отчёт](final-report.md) объясняет методику и результаты;
[отчёт runtime-проверки](verification-report.md) описывает проверки 20 сентября;
[редакторская сверка](editorial-review.md) — исполнение текущего короткого
и офлайн-сценариев 27 сентября.

Все команды выполнять в **Bash из корня своей копии репозитория Jarvis2.0**.
Проверка `test -f scripts/hcr/run.py` останавливает блок при неверном каталоге.
Новые опыты получают отдельные каталоги и схемы. Сохранённые `frozen-v2`,
`prepared-v2` и `run-v2` служат входными свидетельствами и не перезаписываются.

## Перед показом

| Сценарий | Что требуется | Что выполняется заново |
|---|---|---|
| Короткий, 5–7 минут | Python 3, `.venv-hcr/bin/python` с psycopg, PostgreSQL/pgvector на порту 15432 | SQL-поиск и метрики по сохранённым представлениям |
| Полный технический | Всё перечисленное, Java bridge, E5, точная локальная LLM | Также классификации и embeddings |
| Офлайн-резерв | Только Python 3 и сохранённые файлы | Только пересчёт метрик, без поиска |

Для короткого показа модели запускать не нужно. Заранее запустите
**существующий экспериментальный** контейнер после проверки его label и image:

<!-- hcr-command: guarded-start -->
```bash
bash <<'SH'
set -euo pipefail
test -f scripts/hcr/run.py
HCR_IMAGE='pgvector/pgvector@sha256:ccc6e83d6e35e931dc7c5def2022729d5a6c370318d099181995567ff1fb4d6b'
test "$(docker inspect --format '{{index .Config.Labels "org.jarvis.purpose"}}' jarvis-hcr-pgvector)" = hcr-synthetic-experiment
test "$(docker inspect --format '{{.Image}}' jarvis-hcr-pgvector)" = "$(docker image inspect --format '{{.Id}}' "$HCR_IMAGE")"
docker start jarvis-hcr-pgvector
for HCR_ATTEMPT in $(seq 1 30); do
  if docker exec jarvis-hcr-pgvector pg_isready -U hcr -d hcr_experiment; then
    break
  fi
  sleep 1
done
docker exec jarvis-hcr-pgvector pg_isready -U hcr -d hcr_experiment
SH
```

Успех — `accepting connections`. Данные остаются в том же контейнере;
новые результаты короткого опыта будут в отдельной схеме. Несовпадение
label/image — причина остановиться, а не переиспользовать чужую БД.
Для подготовки отсутствующего окружения нужен полный сценарий ниже.

## Короткая демонстрация — 5–7 минут

Выполните блок целиком в одном терминале. `evaluate` запускает живой поиск;
`present.py` читает и показывает файлы. **Классификации и embeddings здесь
сохранены заранее, генерация моделей не выполняется.**

<!-- hcr-command: short-demo -->
```bash
set -euo pipefail
test -f scripts/hcr/run.py
HCR_DEMO_ID="$(date +%Y%m%d_%H%M%S_%N)_$$"
HCR_DEMO_DIR="$(mktemp -d /tmp/jarvis-hcr-demo.XXXXXX)"
python3 scripts/hcr/present.py example \
  --prepared docs/research/hcr/results/prepared-v2 \
  --query q05 --memory m03
.venv-hcr/bin/python scripts/hcr/run.py evaluate \
  --frozen docs/research/hcr/results/frozen-v2 \
  --prepared docs/research/hcr/results/prepared-v2 \
  --schema "hcr_demo_${HCR_DEMO_ID}" \
  --out "$HCR_DEMO_DIR/replay" > "$HCR_DEMO_DIR/evaluate.log" 2>&1
python3 scripts/hcr/present.py results \
  --run "$HCR_DEMO_DIR/replay" --query q05
python3 scripts/hcr/present.py results \
  --run "$HCR_DEMO_DIR/replay" --query q13
python3 scripts/hcr/present.py metrics --run "$HCR_DEMO_DIR/replay" --categories
printf 'Результаты: %s\n' "$HCR_DEMO_DIR"
```

Что проверить на экране и в результатах:

1. `example`: память m03 — про отложенную синхронизацию приложения «Атлас»;
   вопрос q05 модель ошибочно описала как «Издание книги», «Публикация»,
   «Редактирование». Команда только читает `prepared-v2`.
2. `evaluate`: код выхода 0; создано 45 выдач для 15 вопросов и трёх методов.
   В напечатанном каталоге находятся `evaluate.log` и
   `replay/{rankings.json,metrics.json,run.json}`. Новая схема — `hcr_demo_...`.
3. `results`: у Semantic m03 стоит первой; у Classification и Hybrid её
   нет в top5. Исходный текст возвращается по найденному `memory_id`.
4. `results` для q13: эталоны m09, m10 и m11. В top3 Semantic находит
   3/3, Classification — 1/3, Hybrid — 2/3. Hit@3 у всех равен 1, но
   Recall@3 равен соответственно 1, 1/3 и 2/3.
5. `metrics --categories`: общая таблица с `n=15`, `errors=0` в каждом
   режиме, затем пять категорий по три вопроса. Общие значения — ниже.

| Метод | k | Hit@k | Recall@k | MRR@k |
|---|---:|---:|---:|---:|
| Semantic | 1 | 1.0000 | 0.8889 | 1.0000 |
| Semantic | 3 | 1.0000 | 1.0000 | 1.0000 |
| Semantic | 5 | 1.0000 | 1.0000 | 1.0000 |
| Classification | 1 | 0.6667 | 0.5556 | 0.6667 |
| Classification | 3 | 0.8667 | 0.7889 | 0.7556 |
| Classification | 5 | 0.8667 | 0.8667 | 0.7556 |
| Hybrid | 1 | 0.8000 | 0.6889 | 0.8000 |
| Hybrid | 3 | 0.9333 | 0.9111 | 0.8556 |
| Hybrid | 5 | 0.9333 | 0.9333 | 0.8556 |

Вывод для показа: в этом небольшом пилоте дополнительное представление
ухудшило поиск. Это не общий вывод о любых данных. Время и timestamp нового
поиска будут другими; измеренное время SQL/RRF не включает генерацию,
embeddings, вставку и загрузку исходного контекста.

## Полный технический запуск

Это отдельный опыт с новой генерацией, а не обязательная часть защиты.
Команды ниже даны для будущего повторения. Результаты реально выполненных
генераций по датам перечислены в [истории эксперимента](experiment-history.md).
При редактуре документации модели заново не запускались.

Предпосылки: Docker, `uv`, Python 3, JDK 21+, Maven; работающий Ollama на
`127.0.0.1:11434` с `qwen3-coder:30b-16k`, digest
`e97f2035e1a9b0f93f8a5440ddda8b037a7cf2f1efd7f3434e803d006261103e`.
В проверенном окружении Ollama уже запущен. Setup не устанавливает другой
генератор вместо отсутствующего. E5 закреплён revision
`614241f622f53c4eeff9890bdc4f31cfecc418b3`; параметры берутся из frozen-v2.

**1. Новый каталог.** В том же Bash-терминале:

<!-- hcr-command: full-init -->
```bash
set -euo pipefail
test -f scripts/hcr/run.py
HCR_FULL_ID="$(date +%Y%m%d_%H%M%S_%N)_$$"
HCR_FULL_DIR="$(mktemp -d /tmp/jarvis-hcr-full.XXXXXX)"
printf 'Полный запуск: %s\n' "$HCR_FULL_DIR"
```

Успех — напечатан новый `/tmp/jarvis-hcr-full.*`. Все outputs следующих
шагов находятся в нём; `/tmp` не заменяет постоянный архив доказательств.

**2. Подготовка окружения.** Setup устанавливает Python-зависимости и E5,
запускает экспериментальную БД, собирает Java bridge и проверяет локальную LLM.
Для загрузки зависимостей и E5 может требоваться сеть; генерация выполняется локально.

<!-- hcr-command: setup -->
```bash
bash scripts/hcr/setup.sh > "$HCR_FULL_DIR/setup.log" 2>&1
cat "$HCR_FULL_DIR/setup.log"
```

Успех — `HCR dependencies ready`. Создаются `.venv-hcr/`, `target/hcr/java/`,
`target/hcr/runtime.json`; журнал — `setup.log`. Проверен повторный setup
готового окружения; чистая установка на другом компьютере не проверялась.

**3. Версии, контрольные суммы и модели.** Блок только проверяет и печатает:

<!-- hcr-command: full-preflight -->
```bash
set -euo pipefail
test -f scripts/hcr/run.py
test -x .venv-hcr/bin/python
java -version
mvn -version
docker version --format '{{.Server.Version}}'
.venv-hcr/bin/python - <<'PY'
import importlib.metadata
import json
from pathlib import Path
import sys
from urllib.request import urlopen
from huggingface_hub import snapshot_download

sys.path.insert(0, 'scripts/hcr')
from run import verify_frozen, verify_prepared

frozen = Path('docs/research/hcr/results/frozen-v2')
config, _ = verify_frozen(frozen)
verify_prepared(frozen, Path('docs/research/hcr/results/prepared-v2'))
print('Frozen sources, inputs and prepared checksums: PASS')
runtime = json.loads((frozen / 'runtime.json').read_text())
expected = dict(line.split('==', 1) for line in runtime['pip_freeze'] if '==' in line)
for package in ('psycopg', 'torch', 'sentence-transformers', 'huggingface-hub'):
    actual = importlib.metadata.version(package)
    if actual != expected[package]:
        raise SystemExit(f'{package}: expected {expected[package]}, got {actual}')
    print(f'{package}=={actual}: PASS')
embedding = config['embedding']
snapshot = snapshot_download(embedding['model_name'], revision=embedding['model_revision'], local_files_only=True)
print('Pinned E5 local snapshot:', snapshot)
generation = config['generation']
with urlopen(generation['base_url'] + '/api/tags', timeout=15) as response:
    models = json.load(response)['models']
model = next((item for item in models if item['name'] == generation['model']), None)
if model is None or model['digest'] != generation['model_digest']:
    raise SystemExit('Frozen local LLM alias/digest is unavailable; no substitution')
print('Local LLM alias/digest: PASS', model['name'], model['digest'])
PY
docker exec jarvis-hcr-pgvector pg_isready -U hcr -d hcr_experiment
```

Успех — версии, четыре совпадения пакетов, `PASS` для hashes/model digest,
путь E5 и `accepting connections`. При ошибке дальше не переходить.

**4. Тесты.** Пять Python-тестов требуют настоящую экспериментальную БД:

<!-- hcr-command: tests -->
```bash
HCR_TEST_DSN=postgresql://hcr:hcr_local_only@127.0.0.1:15432/hcr_experiment \
  .venv-hcr/bin/python -m unittest discover -s scripts/hcr -p 'test_*.py' -v \
  > "$HCR_FULL_DIR/python-tests.log" 2>&1
mvn -pl apps/memory-service -am \
  -Dtest=ChunkingServiceTest,ChunkingServiceForceSplitTest,MemoryIngestServiceTest,MemoryIngestServiceTransactionTest,EmbeddingClientTest,MemoryServiceTest,MemoryServicePrivacyTest,ReciprocalRankFusionTest \
  -Dsurefire.failIfNoSpecifiedTests=false test \
  > "$HCR_FULL_DIR/java-tests.log" 2>&1
cat "$HCR_FULL_DIR/python-tests.log"
cat "$HCR_FULL_DIR/java-tests.log"
```

Успех — Python: 39 tests, `OK`, без skipped; Java: 46 tests, `BUILD SUCCESS`,
failures/errors/skipped=0. Логи — `python-tests.log`, `java-tests.log`;
Maven XML — `apps/memory-service/target/surefire-reports/`.

**5. Smoke с моделями.** Две записи вне benchmark проходят путь
запись → chunks → embeddings → pgvector → memory_id → исходный текст:

<!-- hcr-command: smoke -->
```bash
.venv-hcr/bin/python scripts/hcr/run.py smoke \
  --schema "hcr_full_smoke_${HCR_FULL_ID}" \
  --out "$HCR_FULL_DIR/smoke.json" > "$HCR_FULL_DIR/smoke.log" 2>&1
cat "$HCR_FULL_DIR/smoke.json"
```

Успех — `status: passed` в `smoke.json`; журнал — `smoke.log`,
новая схема — `hcr_full_smoke_...`. Это проверка адаптера с компонентами
Jarvis, а не полного HTTP/Spring API, auth или асинхронного ingestion.

**6. Новые представления по прежнему протоколу.**

<!-- hcr-command: prepare -->
```bash
.venv-hcr/bin/python scripts/hcr/run.py prepare \
  --frozen docs/research/hcr/results/frozen-v2 \
  --out "$HCR_FULL_DIR/prepared" > "$HCR_FULL_DIR/prepare.log" 2>&1
```

Успех — код 0, 20 memory и 15 query JSON в `prepared/`,
`prepared/prepared-manifest.json`; журнал — `prepare.log`.
Gold в генерацию не передаётся. При ошибке сохраняется диагностика;
ручной ремонт классификаций и подмена модели недопустимы.

**7. Оценка трёх режимов и отдельный пересчёт метрик.**

<!-- hcr-command: full-evaluate -->
```bash
.venv-hcr/bin/python scripts/hcr/run.py evaluate \
  --frozen docs/research/hcr/results/frozen-v2 \
  --prepared "$HCR_FULL_DIR/prepared" \
  --schema "hcr_full_${HCR_FULL_ID}" \
  --out "$HCR_FULL_DIR/run" > "$HCR_FULL_DIR/evaluate.log" 2>&1
.venv-hcr/bin/python scripts/hcr/run.py recompute \
  --benchmark docs/research/hcr/results/frozen-v2/benchmark.json \
  --rankings "$HCR_FULL_DIR/run/rankings.json" \
  --out "$HCR_FULL_DIR/metrics-recomputed.json" \
  > "$HCR_FULL_DIR/recompute.log" 2>&1
```

Успех — коды 0; `run/{rankings.json,metrics.json,run.json}` и
`metrics-recomputed.json`. Журналы — `evaluate.log`, `recompute.log`;
новая схема — `hcr_full_...`. Ошибки остаются в знаменателе 15 вопросов.

**8. Просмотр нового результата.**

<!-- hcr-command: fresh-presentation -->
```bash
python3 scripts/hcr/present.py example \
  --prepared "$HCR_FULL_DIR/prepared" --query q05 --memory m03
python3 scripts/hcr/present.py results --run "$HCR_FULL_DIR/run" --query q05
python3 scripts/hcr/present.py metrics --run "$HCR_FULL_DIR/run" --categories
printf 'Результаты: %s\n' "$HCR_FULL_DIR"
```

Успех — новая запись, три выдачи и таблицы по пяти категориям на экране;
команды не изменяют файлы. Temperature=0 без фиксированного seed не
гарантирует идентичную генерацию. Не выбирать лучший повтор задним числом.

**9. Завершение.** На проверенной машине БД и Ollama существовали заранее;
оставьте их запущенными. Только если контейнер создан именно вашей сессией,
установите `HCR_CREATED_CONTAINER=jarvis-hcr-pgvector` перед этим блоком:

<!-- hcr-command: stop-if-created -->
```bash
if [ "${HCR_CREATED_CONTAINER:-}" = jarvis-hcr-pgvector ]; then
  if [ "$(docker inspect --format '{{index .Config.Labels "org.jarvis.purpose"}}' jarvis-hcr-pgvector)" = hcr-synthetic-experiment ]; then
    docker stop jarvis-hcr-pgvector
  fi
else
  printf 'Контейнер существовал до сессии; оставляем его запущенным.\n'
fi
```

Для существующего контейнера успех — сообщение «оставляем его запущенным».
Ветка `docker stop` сохраняет данные. Удалять volumes и старые схемы не нужно.

## Офлайн-резерв при недоступной БД

Скажите: «Показываю сохранённые выдачи и заново пересчитываю метрики.
Это офлайн-проверка результатов, а не живой поиск». Достаточно Python 3:

<!-- hcr-command: offline -->
```bash
set -euo pipefail
test -f scripts/hcr/run.py
HCR_OFFLINE_DIR="$(mktemp -d /tmp/jarvis-hcr-offline.XXXXXX)"
python3 scripts/hcr/present.py example \
  --prepared docs/research/hcr/results/prepared-v2 --query q05 --memory m03
python3 scripts/hcr/present.py results \
  --run docs/research/hcr/results/run-v2 --query q05
python3 scripts/hcr/present.py results \
  --run docs/research/hcr/results/run-v2 --query q13
python3 scripts/hcr/run.py recompute \
  --benchmark docs/research/hcr/results/frozen-v2/benchmark.json \
  --rankings docs/research/hcr/results/run-v2/rankings.json \
  --out "$HCR_OFFLINE_DIR/metrics.json"
python3 scripts/hcr/present.py metrics --run "$HCR_OFFLINE_DIR" --categories
printf 'Новый offline-пересчёт: %s\n' "$HCR_OFFLINE_DIR/metrics.json"
```

Успех — пример, старые выдачи и заново рассчитанная таблица на экране;
новый файл — напечатанный `metrics.json`. Если недоступна только модель,
можно выполнить короткий сценарий с БД. Без Python остаётся просмотр
[итогового отчёта](final-report.md), без заявления о новом запуске.

## Типовые проблемы

| Симптом | Действие |
|---|---|
| БД не отвечает | Выполнить проверенный блок запуска перед показом; при неуспехе использовать офлайн-резерв. |
| Порт 15432 занят или label/image другой | Не останавливать неизвестный процесс и не менять frozen DSN; выяснить владельца либо перейти к офлайн-показу. |
| Нет `.venv-hcr` или psycopg | Восстановить окружение через setup; если полное окружение недоступно, использовать офлайн-резерв. |
| Нет модели нужного digest, E5 или Java bridge | Не подменять модель; cached SQL остаётся доступен при готовой БД и psycopg. |
| Нарушена контрольная сумма | Сохранить ошибку, сверить изменённый файл; не переписывать manifest. |
| Output или схема уже существуют | Начать новый блок с `mktemp` и новым ID; не удалять старый результат. |
| Невалидный JSON генератора | Сохранить diagnostic; не исправлять ответ вручную. |

Предыдущие версии короткого и офлайн-сценариев выполнены при
редакторской проверке 20.09.2026: [точные команды](results/editorial-20260920/integration/short-demo/commands.sh),
[сверка 45 выдач с run-v2](results/editorial-20260920/integration/short-demo/validation.json),
[офлайн-сверка](results/editorial-20260920/integration/offline/validation.json).
Проверенный блок запуска существующего контейнера также
[сохранён](results/editorial-20260920/integration/guarded-start/commands.sh).
Полные runtime-проверки и отдельные генерации описаны в
[историческом отчёте проверки](verification-report.md).

Текущие блоки повторно выполнены 27.09.2026 без вызова моделей:
[короткий сценарий и сверка 45 выдач](results/editorial-20260927/integration/short-demo/validation.json),
[офлайн-сверка](results/editorial-20260927/integration/offline/validation.json).
