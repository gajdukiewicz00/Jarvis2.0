#!/usr/bin/env python3
"""Read-only terminal presentation of HCR evidence; never runs retrieval or models."""
import argparse
import json
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
BENCHMARK = ROOT / "docs/research/hcr/results/frozen-v2/benchmark.json"
MODES = ("semantic", "classification", "hybrid")
CATEGORIES = {
    "direct_fact": "Прямой факт",
    "paraphrase": "Переформулировка",
    "identifier": "Имя или обозначение",
    "similar_records": "Похожие записи",
    "multi_memory": "Несколько воспоминаний",
}


def read(path):
    return json.loads(Path(path).read_text(encoding="utf-8"))


def example(args):
    memory = read(args.prepared / "memories" / f"{args.memory}.json")
    query = read(args.prepared / "queries" / f"{args.query}.json")
    print(f"Сохранённые представления: {args.prepared}")
    print("Генерация и поиск этой командой не выполняются.\n")
    print(f"Память {memory['memory_id']}: {memory['text']}")
    print("Классификации памяти:")
    for label in memory["classification"]["classifications"]:
        print(f"  - {label}")
    print(f"\nВопрос {query['query_id']}: {query['query']}")
    print("Классификации вопроса:")
    for label in query["classification"]["classifications"]:
        print(f"  - {label}")


def results(args):
    rows = read(args.run / "rankings.json")
    question = next((q for q in read(args.benchmark)["queries"] if q["query_id"] == args.query), None)
    if question is None:
        raise ValueError(f"Неизвестный query_id: {args.query}")
    print(f"Сохранённая выдача: {args.run}")
    print(f"Вопрос {args.query}: {question['query']}")
    print("Эталон: " + ", ".join(question["relevant_memory_ids"]))
    print("Эта команда только показывает файл; живой поиск выполняет run.py evaluate.")
    for mode in MODES:
        matching = [r for r in rows if r["mode"] == mode and r["query_id"] == args.query]
        if len(matching) != 1:
            raise ValueError(f"Ожидалась одна выдача {mode}/{args.query}, найдено {len(matching)}")
        row = matching[0]
        print(f"\n{mode.upper()}: error={row.get('error')}")
        print("rank  memory_id  score         эталон")
        for hit in row["results"]:
            relevant = "да" if hit["memory_id"] in question["relevant_memory_ids"] else "—"
            print(f"{hit['rank']:>4}  {hit['memory_id']:<9}  {hit['score']:.9f}  {relevant}")
        if row.get("context"):
            first = row["context"][0]
            print(f"Первый исходный контекст ({first['memory_id']}): {first['text']}")


def metrics(args):
    saved = read(args.run / "metrics.json")
    print(f"Метрики из файла: {args.run / 'metrics.json'}")
    print("Показ сохранённых чисел; перерасчёт выполняет run.py recompute.")
    sections = [(None, "Общий результат")]
    if args.categories:
        sections += list(CATEGORIES.items())
    for category, title in sections:
        print(f"\n{title}")
        print("mode              n  errors  k    Hit      Recall   MRR")
        for mode in MODES:
            data = saved["by_mode"][mode]
            group = data["overall"] if category is None else data["by_category"][category]
            for k in saved["ks"]:
                values = group["metrics"][str(k)]
                print(f"{mode:<16} {group['query_count']:>2}  {group['error_count']:>6}  {k}  "
                      f"{values['hit']:.4f}   {values['recall']:.4f}   {values['mrr']:.4f}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest="command", required=True)
    p = commands.add_parser("example", help="Исходная запись, вопрос, сохранённые классификации")
    p.add_argument("--prepared", type=Path, required=True)
    p.add_argument("--query", required=True)
    p.add_argument("--memory", required=True)
    p.set_defaults(func=example)
    p = commands.add_parser("results", help="Три сохранённые выдачи одного вопроса")
    p.add_argument("--run", type=Path, required=True)
    p.add_argument("--query", required=True)
    p.add_argument("--benchmark", type=Path, default=BENCHMARK)
    p.set_defaults(func=results)
    p = commands.add_parser("metrics", help="Таблица сохранённых Hit/Recall/MRR")
    p.add_argument("--run", type=Path, required=True)
    p.add_argument("--categories", action="store_true")
    p.set_defaults(func=metrics)
    args = parser.parse_args()
    try:
        args.func(args)
    except (OSError, ValueError, KeyError) as error:
        parser.exit(1, f"HCR presentation error: {error}\n")


if __name__ == "__main__":
    main()
