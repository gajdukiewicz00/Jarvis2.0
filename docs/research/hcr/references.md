# Проверенные первоисточники

Ссылки и относящееся к работе содержание повторно проверены **27 сентября 2026**.
Здесь указаны источники технических
понятий; собственные результаты HCR подтверждаются JSON-артефактами
из [истории экспериментов](experiment-history.md). Показатели других
корпусов, accuracy и результаты генерации ответов не подставляются
в таблицы Hit/Recall/MRR нашего поиска по memory_id.

<a id="rrf"></a>
## 1. Reciprocal Rank Fusion

Cormack, G. V.; Clarke, C. L. A.; Büttcher, S. **Reciprocal Rank Fusion
outperforms Condorcet and individual Rank Learning Methods.** SIGIR 2009,
pp. 758–759. Проверены [авторский PDF](https://plg.uwaterloo.ca/~gvcormac/cormacksigir09-rrf.pdf)
и [библиографическая запись Google Research](https://research.google/pubs/reciprocal-rank-fusion-outperforms-condorcet-and-individual-rank-learning-methods/).

Раздел 1 задаёт сумму `1/(k + rank)` и значение `k=60`. В HCR эта формула
объединяет два списка до 10 кандидатов. Результаты RRF на корпусах авторов
не гарантируют улучшение в нашем эксперименте: его качество измерено отдельно.

<a id="e5"></a>
## 2. Семейство E5 и используемая модель

Wang, L.; Yang, N.; Huang, X.; Yang, L.; Majumder, R.; Wei, F.
**Multilingual E5 Text Embeddings: A Technical Report.** 2024,
arXiv:2402.05672v1. Проверены [библиографическая запись](https://arxiv.org/abs/2402.05672)
и [текст отчёта](https://arxiv.org/html/2402.05672v1).
Источник описывает семейство multilingual E5, обучение и оценку; в HCR
используется готовая small-модель без дообучения.

Отдельно прочитана [карточка intfloat/multilingual-e5-small в закреплённой revision](https://huggingface.co/intfloat/multilingual-e5-small/raw/614241f622f53c4eeff9890bdc4f31cfecc418b3/README.md).
Разделы Usage, FAQ и Limitations подтверждают размерность 384, префиксы
`query: ` / `passage: ` для поиска и ограничение модели в 512 токенов.
В HCR конкретные правила обработки задаёт также
[Jarvis Embedder](../../../apps/embedding-service-py/app/embedder.py):
его `MAX_TEXT_LENGTH` ограничивает текст по символам. Эти два ограничения
нельзя смешивать. Зафиксированные настройки находятся в
[protocol.json](results/frozen-v2/protocol.json).

<a id="hyde"></a>
## 3. Сопоставимый подход к созданию дополнительного представления: HyDE

Gao, L.; Ma, X.; Lin, J.; Callan, J. **Precise Zero-Shot Dense Retrieval
without Relevance Labels.** Препринт 2022, arXiv:2212.10496v1.
Проверены [библиографическая запись](https://arxiv.org/abs/2212.10496)
и [текст, раздел 3](https://arxiv.org/html/2212.10496v1).

HyDE создаёт гипотетический документ по запросу, кодирует его и ищет
реальные документы в пространстве embeddings. Это пример использования
генерации для промежуточного поискового представления. В нашем HCR
создаются три коротких описания **обеих сторон**, а Classification
использует максимум девяти сходств. Работа не является воспроизведением
HyDE и не сравнивает с ним качество. Новизна комбинации относительно всей
литературы не устанавливалась.

<a id="pgvector"></a>
## 4. PostgreSQL/pgvector

Проект **pgvector**, [официальный README версии v0.8.6](https://github.com/pgvector/pgvector/blob/v0.8.6/README.md).
Проверены разделы Getting Started, Querying/Distances и Indexing.
Оператор `<=>` задаёт cosine distance; сходство получают как
`1 - distance`. Документация различает точный и приближённый поиск.
В [SQL адаптера](../../../scripts/hcr/adapter.py) вычисляются точные
расстояния без ANN, затем выполняются агрегация и ограничение выдачи.

Полнота точного поиска ближайших векторов не равна Recall относительно
человеческой разметки: даже точно найденные соседи могут быть нерелевантны.
Это различие существенно при объяснении результата Semantic.

## Границы библиографии

HCR здесь — рабочее имя конкретного прототипа. Перечисленные публикации
объясняют использованные идеи и инструменты, но не подтверждают, что
именно такая комбинация впервые предложена в Jarvis или является
общепринятым методом под этим названием. Непроверенные репозитории и
чужие проценты accuracy не используются как экспериментальные доказательства.
