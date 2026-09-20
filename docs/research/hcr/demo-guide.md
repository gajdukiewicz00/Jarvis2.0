# Демонстрация прототипа поиска HCR

Рабочая папка: `/home/kwaqa/Jarvis/Jarvis2.0`. Команды ниже выполняются в Bash
из корня этого репозитория. Основной научный результат остаётся в `run-v2`;
демонстрационные запуски пишут в новые временные каталоги и отдельные схемы.
Корпус, эталоны, промпты, алгоритмы и сохранённый основной прогон не меняются.

Здесь проверяется исследовательский адаптер с настоящими компонентами
Jarvis, локальными моделями и PostgreSQL/pgvector. Он переиспользует Java
`ChunkingService` и `LlmClient`, а также Python `Embedder`. Это не проверка
полного HTTP/Spring API: authentication, Kafka ingestion и генерация конечного
ответа ассистента в демонстрацию не входят.

## Что подготовить перед показом

Для короткого сценария нужны Python 3, `.venv-hcr/bin/python` с psycopg,
сохранённые `frozen-v2/` и `prepared-v2/`, а также работающий контейнер
`jarvis-hcr-pgvector` на `127.0.0.1:15432`. Ollama, генератор и embedding-модель
в коротком сценарии не вызываются: **SQL retrieval выполняется заново** по
сохранённым настоящим vectors. Для полного сценария дополнительно нужны
Java bridge, E5 snapshot и работающий локальный Ollama с точным model digest.

Если экспериментальный контейнер остановлен, используйте проверку владельца
и образа перед запуском. Этот блок рассчитан на уже существующий контейнер
и загруженный pinned image; при несовпадении он останавливается с ошибкой.

<!-- hcr-command: guarded-start -->
```bash
cd /home/kwaqa/Jarvis/Jarvis2.0
bash <<'SH'
set -euo pipefail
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

Признак успеха — `accepting connections`. Блок не удаляет контейнер, схему
или данные и не запускает модели. Для чистой машины минимальная подготовка
SQL replay описана в [README](../../../scripts/hcr/README.md); она отличается
от полного `setup.sh`. Чистая установка на другой машине не выдаётся за
проверку в текущем готовом окружении.

## Короткий сценарий: 5–7 минут с живым SQL retrieval

Команды выполняются последовательно в одном терминале: переменные нужны
последующим шагам. Чтение исходного примера занимает около минуты,
retrieval — отдельный новый запуск, затем остаётся время объяснить выдачу
и метрики. `present.py` только удобно показывает файлы: он не ищет,
не генерирует классификации и не изменяет алгоритм.

Весь основной сценарий одним исполняемым блоком:

<!-- hcr-command: short-demo -->
```bash
set -euo pipefail
cd /home/kwaqa/Jarvis/Jarvis2.0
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
python3 scripts/hcr/present.py metrics --run "$HCR_DEMO_DIR/replay"
printf 'Результаты: %s\n' "$HCR_DEMO_DIR"
```

**0:00–0:40. Цель и место нового запуска.** Новый каталог создаётся в `/tmp`;
timestamp с наносекундами и PID дают отдельное имя SQL-схемы.
Не использовать `hcr_final_v2` и `run-v2` для нового опыта.

**0:40–2:00. Исходная память и реальные классификации.** В первом выводе
видны запрос про первую версию «Атласа», запись о переносе синхронизации
и по три сохранённых смысловых описания. Классификации запроса ошибочно
говорят об издании книги. Это реальная ошибка модели, сохранённая без
ручного исправления. Исходный текст памяти остаётся правильным.

**2:00–3:00. Все три режима заново в PostgreSQL.**
Команда проверяет контрольные суммы, создаёт новую схему, загружает
сохранённые представления и реально исполняет SQL Semantic/Classification
и RRF Hybrid для 15 вопросов. Модели не вызываются. Успех — завершение
с кодом 0 и файлы `replay/rankings.json`, `metrics.json`, `run.json`.
Подробный вывод находится в `evaluate.log`, а не заполняет экран JSON.
Если команда завершилась ошибкой, сначала прочитать лог; не объявлять
просмотр старых файлов успешным живым запуском.

**3:00–4:30. Именно новая выдача трёх режимов.**
Ожидается: Semantic ставит m03 первым; Classification и Hybrid не находят
его в top5. Для Semantic исходный текст возвращается через memory_id.
В Classification ошибочное толкование запроса изменило представление;
Hybrid не гарантирует исправление: записи из обоих списков получают два
вклада RRF и могут вытеснить правильную запись, найденную одной ветвью.

**4:30–6:00. Метрики нового запуска и ограничение.**
Для неизменённых cached representations ожидается совпадение основного
сравнения: Semantic Hit@1=1.0000, Recall@5=1.0000; Classification
Hit@1=0.6667, Recall@5=0.8667; Hybrid Hit@1=0.8000, Recall@5=0.9333.
Время выполнения может отличаться. `latency_ms` измеряет только SQL/RRF
по готовым векторам: генерация, embeddings, вставка и загрузка исходного
контекста в него не входят. Вывод: дополнительное представление
в этом пилоте ухудшило качество; универсального преимущества не получено.

Таблица, которую должен напечатать новый cached replay:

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

В каждой строке режима `n=15`, `errors=0`. Hit/MRR Semantic при k=1
идеальны, но Recall@1 меньше единицы: один результат не может покрыть
несколько нужных записей. Значения усреднены по вопросам, а не по записям.

Если остаётся минута, второй показательный пример — составной q13:

```bash
python3 scripts/hcr/present.py results \
  --run "$HCR_DEMO_DIR/replay" --query q13
```

Нужны m09, m10 и m11. Semantic находит весь набор в top3,
Classification — одну из трёх, Hybrid — две из трёх. При этом Hit@3=1
у всех: найден хотя бы один эталон, но ещё не все части ответа.

## Полный технический сценарий

Этот сценарий показывает также новую генерацию и embeddings. Он дольше
короткого и требует локальных моделей; запускать его до выступления
или при наличии времени. Новая генерация может дать другие описания:
temperature=0 без фиксированного seed не обещает побитовую идентичность.
Новый результат хранится отдельно и не заменяет основной сохранённый run-v2.

Всё выполнять по порядку в одном Bash-терминале. До запуска должны быть
установлены Docker, `uv`, Python 3, JDK 21+, Maven и работающий локальный
Ollama на `127.0.0.1:11434` с `qwen3-coder:30b-16k` точного digest
`e97f2035e1a9b0f93f8a5440ddda8b037a7cf2f1efd7f3434e803d006261103e`.
На проверенной машине Ollama уже работал; мы не меняем его службу и не
скачиваем другую модель вместо закреплённой. Если exact artifact
отсутствует, это блокер полной генерации, но cached replay остаётся доступен.

1. **Перейти в корень и создать новый каталог.**

<!-- hcr-command: full-init -->
```bash
set -euo pipefail
cd /home/kwaqa/Jarvis/Jarvis2.0
HCR_FULL_ID="$(date +%Y%m%d_%H%M%S_%N)_$$"
HCR_FULL_DIR="$(mktemp -d /tmp/jarvis-hcr-full.XXXXXX)"
printf 'Полный запуск: %s\n' "$HCR_FULL_DIR"
```

   Успех — напечатан новый каталог `/tmp/jarvis-hcr-full.*`. Все новые
   результаты следующего опыта пишутся в него. Не переиспользовать ID
   и каталог предыдущего опыта; `/tmp` не заменяет постоянный архив.

2. **Подготовить зависимости и экспериментальное окружение.**

<!-- hcr-command: setup -->
```bash
bash scripts/hcr/setup.sh > "$HCR_FULL_DIR/setup.log" 2>&1
cat "$HCR_FULL_DIR/setup.log"
```

   Выполняется из корня. Setup создаёт `.venv-hcr`, если её нет, проверяет
   Python-зависимости, закреплённый E5 snapshot и локальную модель,
   проверяет label/image существующего экспериментального контейнера и
   запускает его, собирает Java bridge. Может понадобиться сеть для открытых
   зависимостей; платные API не используются. Результаты — `setup.log`,
   `.venv-hcr/`, `target/hcr/java/`, `target/hcr/runtime.json`. Успех —
   `HCR dependencies ready`. При ошибке читать `setup.log` и не переходить
   к генерации. На этой машине проверен повторный setup готового окружения;
   чистая установка на другом компьютере отдельно не проверялась.

   Этот шаг намеренно стоит до проверки `.venv-hcr`: отсутствие virtualenv
   не должно обрывать инструкцию раньше команды её создания.

3. **Проверить версии, контрольные суммы и модели.** Из корня:

<!-- hcr-command: full-preflight -->
```bash
set -euo pipefail
cd /home/kwaqa/Jarvis/Jarvis2.0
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

   Успех — версии Java/Maven/Docker, четыре совпадения Python packages,
   `PASS` для checksum/model digest, путь pinned E5 и `accepting connections`.
   Блок печатает результат на экран и не меняет экспериментальные артефакты.
   Pinned E5: `intfloat/multilingual-e5-small`, revision
   `614241f622f53c4eeff9890bdc4f31cfecc418b3`, размерность 384.
   Контрольные суммы проверяют исходники и данные из manifest; список
   Python-пакетов и Java dependencies отдельно записан в frozen runtime/build.

4. **Запустить тесты прототипа и относящиеся к памяти Java-тесты.** Из корня:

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

   Успех — Python: `Ran 39 tests`, `OK`, без skipped (пять тестов используют
   настоящий PostgreSQL/pgvector); Java: `BUILD SUCCESS`, всего 46 tests,
   failures/errors/skipped=0. Логи сохраняются в новом каталоге; Maven также
   пишет обычные отчёты в `apps/memory-service/target/surefire-reports/`.
   Пропущенный PostgreSQL-тест не считается пройденным. Эти тесты не
   заменяют проверку работающего HTTP/Spring API.

5. **Проверить адаптер на отдельных smoke-примерах.** Из корня:

<!-- hcr-command: smoke -->
```bash
.venv-hcr/bin/python scripts/hcr/run.py smoke \
  --schema "hcr_full_smoke_${HCR_FULL_ID}" \
  --out "$HCR_FULL_DIR/smoke.json" > "$HCR_FULL_DIR/smoke.log" 2>&1
cat "$HCR_FULL_DIR/smoke.json"
```

   Проверяются две синтетические записи вне benchmark: запись → Java
   chunker → настоящие embeddings → pgvector → найденный memory_id →
   исходный текст, а также локальная генерация классификаций. Успех — код 0
   и `smoke.json` со `status: passed`. Данные БД лежат в новой схеме
   `hcr_full_smoke_...`, лог — в `smoke.log`.
   Это компонентный сквозной сценарий адаптера, не HTTP/Spring endpoint.

6. **Сгенерировать представления заново по прежнему frozen-v2.** Из корня:

<!-- hcr-command: prepare -->
```bash
.venv-hcr/bin/python scripts/hcr/run.py prepare \
  --frozen docs/research/hcr/results/frozen-v2 \
  --out "$HCR_FULL_DIR/prepared" > "$HCR_FULL_DIR/prepare.log" 2>&1
```

   Будут 20 генераций для памяти и 15 для запросов, по три описания.
   Память не получает вопросы/gold, запрос не получает ожидаемые ответы.
   Успех — код 0, 35 item JSON и `prepared/prepared-manifest.json`.
   Raw ответы, usage, время и vectors сохранены рядом с ID; журнал —
   `prepare.log`. При ошибке generation остаются diagnostics; поиск не
   объявляется выполненным. Повторный `freeze` не нужен: параметры уже
   зафиксированы. Не исправлять классификации вручную и не отбирать лучший
   из нескольких запусков после просмотра метрик.

7. **Выполнить новое сравнение и отдельно пересчитать его метрики.** Из корня:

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

   Первый шаг пишет новые `run/rankings.json`, `run/metrics.json`,
   `run/run.json`; второй считает метрики по этим rankings без БД и моделей.
   Успех — оба кода 0 и соответствующие файлы. В `run.json` должна быть
   новая схема, все 45 поисков учитываются, ошибка не исчезает из знаменателя.
   Логи — `evaluate.log` и `recompute.log`. Здесь используется тот же
   интерпретатор Python, чтобы избежать различий округления последнего бита.

8. **Посмотреть новые представления, выдачу и категории.** Из корня:

<!-- hcr-command: fresh-presentation -->
```bash
python3 scripts/hcr/present.py example \
  --prepared "$HCR_FULL_DIR/prepared" --query q05 --memory m03
python3 scripts/hcr/present.py results --run "$HCR_FULL_DIR/run" --query q05
python3 scripts/hcr/present.py metrics --run "$HCR_FULL_DIR/run" --categories
printf 'Результаты: %s\n' "$HCR_FULL_DIR"
```

   На экране должны быть данные нового каталога и таблицы для общего
   результата и пяти категорий. Файлы эта команда не меняет. Не требовать
   улучшения метрик или идентичной модельной ошибки: это повторная генерация.

9. **Остановка окружения.** В текущем окружении контейнер существовал до
   проверки, поэтому оставляем его запущенным. Ollama также существовал
   заранее и не управляется этими командами. Установка на чистой машине
   может создать контейнер; только если это подтверждено журналом текущей
   сессии, перед условным блоком присвоить переменной
   `HCR_CREATED_CONTAINER` значение `jarvis-hcr-pgvector`.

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

   Из корня; для проверенного окружения ожидается сообщение, что контейнер
   оставлен запущенным, без изменений данных. Ветка остановки сохраняет
   данные контейнера и применима только к созданному в текущей сессии
   экспериментальному сервису. Не применять удаление volumes или старых схем.

## Резервный сценарий: полностью offline

Если БД недоступна, честно сказать: «Сейчас показываю сохранённый основной
прогон и выполняю только новый пересчёт метрик; живой SQL не запущен».
Модели, Docker и сеть для этих команд не нужны.

<!-- hcr-command: offline -->
```bash
set -euo pipefail
cd /home/kwaqa/Jarvis/Jarvis2.0
HCR_OFFLINE_DIR="$(mktemp -d /tmp/jarvis-hcr-offline.XXXXXX)"
python3 scripts/hcr/present.py example \
  --prepared docs/research/hcr/results/prepared-v2 --query q05 --memory m03
python3 scripts/hcr/present.py results \
  --run docs/research/hcr/results/run-v2 --query q05
python3 scripts/hcr/run.py recompute \
  --benchmark docs/research/hcr/results/frozen-v2/benchmark.json \
  --rankings docs/research/hcr/results/run-v2/rankings.json \
  --out "$HCR_OFFLINE_DIR/metrics.json"
python3 scripts/hcr/present.py metrics --run "$HCR_OFFLINE_DIR" --categories
printf 'Новый offline-пересчёт: %s\n' "$HCR_OFFLINE_DIR/metrics.json"
```

Если недоступна только LLM, короткий сценарий с живой БД остаётся доступен.
Если нет даже Python, открыть `final-report.md`, `run-v2/metrics.json` и
`run-v2/rankings.json` как сохранённые документы и не заявлять новый запуск.

## Объяснение на 60–90 секунд

«Я исследую поиск в долговременной памяти AI-ассистента. Обычный Semantic
сравнивает вектор запроса с векторами исходных записей. В варианте
Classification локальная языковая модель заранее создаёт три коротких
смысловых описания каждой записи, а для запроса — ещё три. Мы сравниваем
все девять пар и берём максимальное сходство. Hybrid объединяет ранги
двух поисков через RRF, не складывая несопоставимые исходные оценки.

Для проверки зафиксированы 20 синтетических воспоминаний и 15 вопросов
пяти типов. Другой агент проверил разметку до поиска. Измерены Hit, Recall
и MRR при k равном 1, 3 и 5. Сейчас я запускаю настоящий поиск в отдельной
PostgreSQL по сохранённым embeddings; модель заново не вызывается.

В этом небольшом опыте обычный Semantic оказался лучше: он нашёл хотя бы
один эталон первым во всех вопросах, а все нужные воспоминания — в top3.
Classification иногда теряет конкретные признаки или неверно понимает
запрос. Отрицательный результат тоже полезен: он показывает ограничения
этой реализации. Это пилот, а не доказательство качества на любых данных.
Код и материалы готовились с помощью AI-агентов; я показываю реальные
артефакты и не представляю автоматически написанный код как полностью
написанный вручную».

## Семь терминов простыми словами

| Термин | Объяснение |
|---|---|
| Embedding | Числовое представление текста; здесь 384 координаты, по которым сравнивают смысловую близость. |
| Гипотетическая классификация | Короткое свободное смысловое описание, предложенное моделью; это не достоверная новая информация и не метка из фиксированного списка. |
| Cosine similarity | Сходство направлений двух векторов: чем оно выше, тем ближе представления по этой модели. |
| RRF | Объединение мест в двух выдачах: каждая найденная запись получает `1/(60+rank)` от каждого списка. |
| Hit@k | Для одного вопроса: 1, если среди первых k есть хотя бы один нужный memory_id, иначе 0; в таблице — доля таких вопросов. |
| Recall@k | Доля всех необходимых memory_id, попавших в первые k; в таблице эта доля усреднена по вопросам. |
| MRR@k | Для каждого вопроса берём 1 / место первого правильного memory_id (или 0, если в первых k его нет), затем усредняем по вопросам. |

## Ответы на вопросы преподавателя

**Почему Semantic идеален?** Это маленький корпус коротких записей;
вопросы имеют естественные пересечения с текстами, а embedding-модель
хорошо различила их. При k=1 Recall всё же 0.8889 из-за составных вопросов.
Потолок этого набора не означает идеальную production-память.

**Почему Classification хуже?** Генерация может потерять имя окружения,
обобщить важный признак или исказить смысл. Например, «Атлас» стал книгой,
а в одной классификации Лион превратился в Лондон. Максимум одной пары
может также поднять запись по слишком общей теме. Это наблюдения,
не отдельный эксперимент по причинности каждого фактора.

**Есть ли ценность у отрицательного результата?** Да: реализованы три
сопоставимых метода, проверены формулы, сохранён воспроизводимый протокол
и показаны конкретные ограничения. Улучшение не было условием успеха.

**Это готовая функция API Jarvis?** Нет. Это исследовательский модуль,
переиспользующий реальные компоненты и собственную изолированную схему БД.
Подключение к production API и проверка auth/async ingestion — отдельная работа.

**Что именно воспроизводится?** Cached replay повторяет SQL по тем же vectors
и классификациям; ранги и оценки уже проверялись. Новый пересчёт метрик
не требует моделей. Новая генерация по тем же настройкам может отличаться,
поэтому хранится отдельно. Для floating point между версиями Python
используется допуск 1e-12, а не требование равенства последнего бита.

**Разве 15 вопросов достаточно?** Достаточно для пилотной проверки
работоспособности, но недостаточно для статистически устойчивого вывода.
Всего три вопроса на категорию; обобщение на другие данные не заявляется.

**Что можно сделать дальше?** Подготовить более крупный независимый corpus,
проверить длинные записи и несколько генераторов, отдельно оценить
достоверность классификаций. Новый этап потребует заранее нового протокола;
текущий набор нельзя настраивать задним числом. Лексический и временной
поиск возможны в дальнейшей работе, здесь их не добавляли.

**Что изменилось между v1 и v2?** В v1 parser остановил подготовку из-за
невалидного JSON. В v2 добавили JSON schema на уровне генерации через
существующий клиент. Сохранённые prompts v1/v2 одинаковы побайтово;
старое утверждение об изменении экранирования в документации исправлено.
Первого оценочного поиска в v1 не было; все 35 объектов v2 подготовлены заново.

**Где участие AI и человека?** Код, benchmark и тексты готовились при помощи
AI-агентов с разделением задач; разметку и результаты проверяли независимо.
Пользователь должен объяснять метод и ограничения своими словами.
Не заявлять, что весь код написан вручную, и не выдавать автоматическую
проверку за независимое исследование другой научной группы.

## Если что-то не запускается

| Симптом | Что проверить и как продолжить |
|---|---|
| БД не отвечает / connection refused | Проверить `docker exec jarvis-hcr-pgvector pg_isready -U hcr -d hcr_experiment`; запустить только контейнер с проверенными label и image. Если не удалось — offline-сценарий с явным объявлением ограничения. |
| Порт 15432 занят | Не останавливать неизвестный процесс. Установить, принадлежит ли порт существующему HCR-контейнеру. Не менять frozen DSN для обхода; использовать готовый безопасный экземпляр или offline. |
| Контейнер существует с другим label/image | Не переиспользовать и не удалять его. Проверка должна завершиться ошибкой; сначала выяснить происхождение контейнера. |
| Нет `.venv-hcr` или psycopg | Для live cached replay установить только psycopg в отдельную venv по README; для offline хватит Python 3. Полный setup нужен лишь для полного сценария. |
| LLM отсутствует или digest другой | Не подменять модель/alias. Короткий live SQL и offline продолжают работать; полную генерацию отложить до наличия точного локального артефакта. |
| Не найден E5 snapshot / Java bridge | Использовать cached replay; полное окружение восстановить через setup при доступных зависимостях. |
| `Frozen input/source changed` / cache checksum mismatch | Сохранить диагностику и проверить, какой файл изменён. Не редактировать manifest, чтобы скрыть расхождение. Запустить подтверждённую неизменённую копию или показать старые артефакты как offline. |
| Output уже существует | Создать новый каталог через `mktemp -d`; не удалять доказательства и не перезаписывать основной run. |
| Schema уже использована | Создать новый ID с timestamp и PID; не применять DROP/очистку старой схемы. |
| Генератор вернул невалидный JSON | Открыть diagnostic; ручной repair или скрытый fallback недопустим. Основной cached-v2 остаётся доступен. |

## Где лежат материалы

- [Основной отчёт](final-report.md), [аудит](audit-components.md),
  [промежуточный отчёт](intermediate-report.md), [методологическое ревью](methodology-review.md).
- [Повторная проверка и готовность демонстрации](verification-report.md).
- [Зафиксированный корпус](results/frozen-v2/benchmark.json),
  [manifest](results/frozen-v2/manifest.json), [настройки](results/frozen-v2/protocol.json).
- [Основная выдача](results/run-v2/rankings.json), [метрики](results/run-v2/metrics.json),
  [история диагностики v1](results/diagnostic-v1.md).
- Повторная проверка 2026-09-19 сохраняется отдельно в
  `results/verification-20260919/`; её журнал отделяет фактически запущенные
  команды от инструкций для других машин. Новые demo outputs сохраняются
  в каталоге, напечатанном последней командой, и не заменяют основной run-v2.

## Свидетельства предыдущей проверки 2026-09-19

Главный агент исполнил защищённый блок запуска и **точно весь единый блок
короткого сценария из этой инструкции**. Оба завершились с кодом 0.
Новый SQL retrieval дал 45 выдач с теми же IDs, рангами, scores, исходными
контекстами и метриками, что основной run-v2. Это проверка живого поиска
по сохранённым vectors, а не только просмотр прежних JSON.

Свидетельства: [исполненный short-demo.sh](results/verification-20260919/short-demo/short-demo.sh),
[вывод терминала](results/verification-20260919/short-demo/short-demo.stdout.txt),
[validation.json](results/verification-20260919/short-demo/validation.json),
[новые rankings](results/verification-20260919/short-demo/artifacts/replay/rankings.json).
Временный результат проверки — `/tmp/jarvis-hcr-demo.Fxcq4a`; копия
доказательств хранится в репозитории и не зависит от срока жизни `/tmp`.
Следующий запуск создаст другие каталог и схему.

Отдельный runner повторил 39 Python-тестов, включая пять с настоящей БД,
и 46 Java-тестов: failures/errors/skipped=0. Smoke адаптера с моделями
прошёл. Также выполнена **одна полная новая подготовка всех 35 объектов**
без cache hits и без generation diagnostics, затем 45 поисков без ошибок.
Это отдельный результат: классификации изменились у 21 из 35 объектов,
хотя модель и настройки те же. Hit@1 новой генерации: Semantic 1.0000,
Classification 0.6000, Hybrid 0.7333; Recall@5: 1.0000, 0.9333, 1.0000.
Исходный cached run не заменён более удачным вариантом; эти числа показывают
вариативность генерации, а не улучшение настроенного метода.

Подробности: [runtime summary](results/verification-20260919/runtime/verification-summary.json),
[сопоставление свежей генерации](results/verification-20260919/runtime/fresh-comparison.json),
[fresh metrics](results/verification-20260919/runtime/fresh-run/metrics.json).
Полная последовательность новой генерации уже проверена runner; для проверки
оформления инструкции она второй раз не запускалась.

В текущем подготовленном окружении также выполнены идемпотентный полный
`setup.sh` и точный блок предварительных проверок полного сценария:
оба завершились с кодом 0. Свидетельства:
[setup command](results/verification-20260919/guide-validation/setup.command.json),
[preflight command](results/verification-20260919/guide-validation/full-preflight.command.json),
[preflight output](results/verification-20260919/guide-validation/full-preflight.stdout.txt).
Это не проверка чистой установки на другом компьютере; аварийное отключение
БД, конфликт порта и остановка существующих сервисов не выполнялись.

Точный offline-блок также выполнен с кодом 0; на экран выведены заново
пересчитанные метрики из нового каталога. Проверка и результат:
[offline command](results/verification-20260919/guide-validation/offline.command.json),
[offline verification](results/verification-20260919/guide-validation/offline-verification.json),
[offline metrics](results/verification-20260919/guide-validation/offline-metrics.json).


## Финальная повторная проверка 2026-09-20

**Короткая демонстрация готова.** Главный агент повторно исполнил защищённый
запуск БД и точный блок короткого сценария в указанном порядке. Код выхода
0; все 45 выдач совпали с run-v2 по IDs, порядку, scores и исходным
контекстам, метрики совпали точно. Отличаются время выполнения и timestamp.
Свидетельства:
[исполненный скрипт](results/verification-20260920-main-20260920T092926Z/short-demo/short-demo.sh),
[вывод](results/verification-20260920-main-20260920T092926Z/short-demo/stdout.txt),
[сопоставление](results/verification-20260920-main-20260920T092926Z/short-demo/validation.json),
[новые rankings](results/verification-20260920-main-20260920T092926Z/short-demo/artifacts/replay/rankings.json).

Точный блок проверки окружения и offline-сценарий также завершились успешно:
[окружение](results/verification-20260920-main-20260920T092926Z/environment/stdout.txt),
[offline-проверка](results/verification-20260920-main-20260920T092926Z/offline/validation.json).
Ветка остановки существующего контейнера ничего не остановила — это
ожидаемый результат. БД первоначально была остановлена; её запустили
после проверки label и закреплённого image. Другие сервисы не меняли.

Отдельный runtime-агент повторил setup, 39 Python-тестов (в том числе пять
с реальным PostgreSQL), 46 Java-тестов и smoke с настоящими моделями.
Failures/errors/skipped=0; [счётчики тестов](results/verification-20260920-runtime/test-counts-and-recompute.json),
[smoke](results/verification-20260920-runtime/smoke.json).

Выполнена **одна новая подготовка всех 35 объектов** без cache hits
и generation diagnostics, затем 45 поисков без ошибок. У 26 из 35
объектов изменились классификации; embeddings исходных текстов и запросов
совпали у всех 35. Результаты новой генерации хранятся отдельно:
[сравнение](results/verification-20260920-runtime/fresh-comparison.json),
[метрики](results/verification-20260920-runtime/fresh-run/metrics.json).

| Метод | Hit@1 исходный/cached | Hit@1 новая генерация 20.09 | Recall@5 новая генерация |
|---|---:|---:|---:|
| Semantic | 1.0000 | 1.0000 | 1.0000 |
| Classification | 0.6667 | 0.5333 | 0.8111 |
| Hybrid | 0.8000 | 0.6667 | 1.0000 |

Качество первых результатов ухудшилось; полнота Hybrid в top5 выросла.
Это вариативность новой генерации при прежнем протоколе, а не выбранный
«лучший» прогон. Исходная таблица остаётся главным результатом пилота.
Короткая демонстрация использует исходные prepared-v2, поэтому показывает
именно исходные метрики и исходную ошибку толкования «Атласа».

Независимая сверка снова подтвердила равенство prompts v1/v2 и добавление
JSON schema в Java transport. Исправленное описание уже существовало
при начале текущей проверки; frozen-файлы не редактировались. Все детали
текущей проверки находятся в [verification-report.md](verification-report.md).
Свидетельства 2026-09-19 выше сохранены как история и не выдаются за запуск
2026-09-20.
