#!/usr/bin/env python3
"""Frozen, local-only HCR pilot. See README.md for exact reproduction commands."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import subprocess
import sys
import time
from datetime import datetime, timezone

ROOT = Path(__file__).resolve().parents[2]
HERE = Path(__file__).resolve().parent
MODES = ("semantic", "classification", "hybrid")


def read(path):
    return json.loads(Path(path).read_text(encoding="utf-8"))


def write(path, value):
    path = Path(path)
    path.parent.mkdir(parents=True, exist_ok=True)
    # Refuse silent replacement of evidence.
    with path.open("x", encoding="utf-8") as output:
        json.dump(value, output, ensure_ascii=False, indent=2, allow_nan=False)
        output.write("\n")


def digest(path):
    return hashlib.sha256(Path(path).read_bytes()).hexdigest()


def now():
    return datetime.now(timezone.utc).isoformat()


def source_paths():
    paths = [p for p in HERE.iterdir() if p.suffix in (".py", ".java", ".sh", ".sql", ".json", ".txt")]
    paths += list((ROOT / "apps/embedding-service-py/app").glob("*.py"))
    paths += list((ROOT / "apps/llm-service/src/main/java/org/jarvis/llm/dto").glob("*.java"))
    paths += [ROOT / p for p in (
        "apps/memory-service/src/main/java/org/jarvis/memory/service/ChunkingService.java",
        "apps/llm-service/src/main/java/org/jarvis/llm/client/LlmClient.java",
        "apps/llm-service/src/main/java/org/jarvis/llm/client/LlmProvider.java",
        "apps/llm-service/src/main/java/org/jarvis/llm/model/Emotion.java",
        "docs/research/hcr/benchmark-review.md")]
    return sorted(set(paths))


def freeze(args):
    from metrics import validate_benchmark
    benchmark = read(HERE / "benchmark.json")
    validate_benchmark(benchmark)
    smoke = read(args.smoke)
    if smoke.get("status") != "passed":
        raise ValueError("A successful independent smoke is required before freeze")
    output = Path(args.out)
    output.mkdir(parents=True, exist_ok=False)
    for name in ("benchmark.json", "protocol.json", "prompts.json"):
        write(output / name, read(HERE / name))
    # These generation inputs deliberately exclude labels and the opposite side.
    write(output / "memory_inputs.json", benchmark["memories"])
    write(output / "query_inputs.json", [
        {"query_id": q["query_id"], "query": q["query"]} for q in benchmark["queries"]])
    write(output / "smoke.json", smoke)
    write(output / "runtime.json", read(ROOT / "target/hcr/runtime.json"))
    write(output / "java-build.json", read(ROOT / "target/hcr/java/build-manifest.json"))
    manifest = {
        "created_at": now(), "protocol_version": read(output / "protocol.json")["protocol_version"],
        "git_head": subprocess.check_output(["git", "rev-parse", "HEAD"], cwd=ROOT, text=True).strip(),
        "code_version": "git HEAD plus SHA-256 of exact working source files below",
        "sources": {str(p.relative_to(ROOT)): digest(p) for p in source_paths()},
        "frozen_files": {p.name: digest(p) for p in sorted(output.iterdir())},
        "rules": "No changes after evaluation. Objective corrections require a new labeled freeze and run; preserve old evidence.",
    }
    manifest["code_sha256"] = hashlib.sha256(json.dumps(manifest["sources"], sort_keys=True).encode()).hexdigest()
    write(output / "manifest.json", manifest)
    print(json.dumps({"frozen": str(output), "code_sha256": manifest["code_sha256"]}))


def verify_frozen(folder):
    folder = Path(folder)
    manifest = read(folder / "manifest.json")
    for name, expected in manifest["frozen_files"].items():
        if digest(folder / name) != expected:
            raise ValueError(f"Frozen input changed: {name}")
    for name, expected in manifest["sources"].items():
        if digest(ROOT / name) != expected:
            raise ValueError(f"Frozen source changed: {name}; create a documented new protocol version")
    return read(folder / "protocol.json"), read(folder / "prompts.json")


def adapter_and_store(config, schema):
    from adapter import JarvisAdapter, PgVectorStore
    return (JarvisAdapter(config), PgVectorStore(config["database"]["dsn"], schema,
                                               config["embedding"]["dimension"],
                                               config["search"]["min_similarity"]))


def smoke(args):
    from classification import classify
    from ranking import rrf
    config, prompts = read(HERE / "protocol.json"), read(HERE / "prompts.json")
    adapter, store = adapter_and_store(config, args.schema)
    started = time.perf_counter()
    store.initialize()
    examples = [
        ("smoke01", "Запасной ключ от мастерской лежит в зелёной коробке на верхней полке шкафа. После работы ключ нужно вернуть туда же, чтобы следующий участник мог открыть дверь."),
        ("smoke02", "Репетиция школьного хора состоится в четверг вечером в большом зале. Участникам нужно принести ноты, карандаш и бутылку воды для перерыва между песнями.")]
    evidence = []
    for memory_id, original in examples:
        chunks = adapter.chunk(original)
        vectors = adapter.embed(chunks, "passage")
        store.save_memory(memory_id, original, chunks, vectors)
        labels = classify(adapter, prompts["memory"], original)
        store.save_classifications(memory_id, labels["classifications"], adapter.embed(labels["classifications"], "passage"))
        evidence.append(dict(memory_id=memory_id, text=original, chunks=chunks,
                             embedding_dimensions=[len(v) for v in vectors], classification=labels))
    query = "Где находится запасной ключ от мастерской?"
    labels = classify(adapter, prompts["query"], query)
    semantic = store.semantic(adapter.embed([query], "query")[0], limit=10)
    classification = store.classification(adapter.embed(labels["classifications"], "query"), limit=10)
    hybrid = rrf(semantic, classification)
    assert semantic and semantic[0]["memory_id"] == "smoke01", semantic
    assert classification and classification[0]["memory_id"] == "smoke01", classification
    context = store.original_text(semantic[0]["memory_id"])
    assert context == examples[0][1]
    write(args.out, dict(status="passed", timestamp=now(), schema=args.schema, memories=evidence,
                         query=query, query_classification=labels, semantic=semantic,
                         classification=classification, hybrid=hybrid, original_context=context,
                         elapsed_seconds=time.perf_counter()-started))
    adapter.close()
    store.close()
    print(f"Smoke passed: {args.out}")


def prepare(args):
    from adapter import JarvisAdapter
    from classification import classify
    config, prompts = verify_frozen(args.frozen)
    folder, output = Path(args.frozen), Path(args.out)
    output.mkdir(parents=True, exist_ok=True)
    seal = {"manifest_sha256": digest(folder / "manifest.json")}
    provenance = output / "provenance.json"
    if provenance.exists():
        if read(provenance) != seal:
            raise ValueError("Prepared cache belongs to a different frozen protocol")
    else:
        write(provenance, seal)
    if (output / "prepared-manifest.json").exists():
        verify_prepared(folder, output)
        print("Using complete persisted representations; no model calls")
        return
    ledger_path = output / "progress.jsonl"
    ledger = {}
    if ledger_path.exists():
        for line in ledger_path.read_text(encoding="utf-8").splitlines():
            entry = json.loads(line)
            if entry["file"] in ledger:
                raise ValueError("Duplicate partial cache ledger entry")
            ledger[entry["file"]] = entry["sha256"]
    adapter = JarvisAdapter(config)
    # Do all memory generation first; each call sees one memory text only.
    for kind, input_name, id_key, text_key, role in (
        ("memories", "memory_inputs.json", "memory_id", "text", "passage"),
        ("queries", "query_inputs.json", "query_id", "query", "query")):
        for item in read(folder / input_name):
            target = output / kind / (item[id_key] + ".json")
            cache_key = str(target.relative_to(output))
            if target.exists():
                if ledger.get(cache_key) != digest(target):
                    raise ValueError(f"Unsealed or modified partial cache: {cache_key}; preserve it and use a new prepared directory")
                cached = read(target)
                if any(cached.get(key) != value for key, value in item.items()):
                    raise ValueError(f"Cached input differs from frozen input: {cache_key}")
                print(f"Cached {kind}/{item[id_key]}", flush=True)
                continue
            start = time.perf_counter()
            try:
                labels = classify(adapter, prompts["memory" if kind == "memories" else "query"], item[text_key])
            except Exception as exc:
                write(output / "diagnostics" / f"{item[id_key]}-{time.time_ns()}.json",
                      {"id": item[id_key], "phase": "classification_generation", "error": str(exc),
                       "created_at": now(), "status": "diagnostic_not_evaluation"})
                adapter.close()
                raise
            class_vectors = adapter.embed(labels["classifications"], role)
            if kind == "memories":
                chunks = adapter.chunk(item[text_key])
                if not chunks:
                    raise ValueError(f"No chunks for {item[id_key]}")
                representation = {"chunks": chunks, "embeddings": adapter.embed(chunks, role)}
            else:
                representation = {"embedding": adapter.embed([item[text_key]], role)[0]}
            write(target, {**item, **representation, "classification": labels,
                           "classification_embeddings": class_vectors,
                           "preparation_elapsed_ms": (time.perf_counter()-start)*1000})
            with ledger_path.open("a", encoding="utf-8") as log:
                log.write(json.dumps({"file": cache_key, "sha256": digest(target)}) + "\n")
                log.flush()
                os.fsync(log.fileno())
            print(f"Prepared {kind}/{item[id_key]}", flush=True)
    adapter.close()
    files = sorted(output.glob("memories/*.json")) + sorted(output.glob("queries/*.json")) + [provenance]
    write(output / "prepared-manifest.json", {**seal, "created_at": now(),
          "files": {str(p.relative_to(output)): digest(p) for p in files}})


def verify_prepared(frozen, prepared):
    frozen, prepared = Path(frozen), Path(prepared)
    manifest = read(prepared / "prepared-manifest.json")
    if manifest["manifest_sha256"] != digest(frozen / "manifest.json"):
        raise ValueError("Prepared representations do not match frozen protocol")
    expected_files = {"provenance.json"}
    for kind, input_name, id_key in (("memories", "memory_inputs.json", "memory_id"),
                                    ("queries", "query_inputs.json", "query_id")):
        expected_files.update(f"{kind}/{item[id_key]}.json" for item in read(frozen / input_name))
    if set(manifest["files"]) != expected_files:
        raise ValueError("Prepared manifest must cover exactly the frozen memories and queries")
    for name, expected in manifest["files"].items():
        if digest(prepared / name) != expected:
            raise ValueError(f"Saved representation changed: {name}")


def evaluate_run(args):
    from adapter import PgVectorStore
    from metrics import evaluate
    from ranking import rrf
    config, _ = verify_frozen(args.frozen)
    verify_prepared(args.frozen, args.prepared)
    prepared, output = Path(args.prepared), Path(args.out)
    output.mkdir(parents=True, exist_ok=False)
    benchmark = read(Path(args.frozen) / "benchmark.json")
    search = config["search"]
    store = PgVectorStore(config["database"]["dsn"], args.schema,
                          config["embedding"]["dimension"], search["min_similarity"])
    store.initialize()
    for memory in benchmark["memories"]:
        item = read(prepared / "memories" / (memory["memory_id"] + ".json"))
        store.save_memory(item["memory_id"], item["text"], item["chunks"], item["embeddings"])
        store.save_classifications(item["memory_id"], item["classification"]["classifications"], item["classification_embeddings"])
    # Reused schemas must not contain extra memories from another run.
    actual_ids = {row[0] for row in store.connection.execute("SELECT memory_id FROM hcr_memory").fetchall()}
    if actual_ids != {item["memory_id"] for item in benchmark["memories"]}:
        raise ValueError("Schema contains memories outside the frozen corpus; use a fresh schema")
    runs = []
    for query in benchmark["queries"]:
        item = read(prepared / "queries" / (query["query_id"] + ".json"))
        lists, errors, elapsed = {}, {}, {}
        for mode in ("semantic", "classification"):
            start = time.perf_counter()
            try:
                lists[mode] = (store.semantic(item["embedding"], search["candidate_limit"])
                               if mode == "semantic" else store.classification(item["classification_embeddings"], search["candidate_limit"]))
                errors[mode] = None
            except Exception as exc:
                lists[mode], errors[mode] = [], f"{type(exc).__name__}: {exc}"
            elapsed[mode] = (time.perf_counter()-start)*1000
        start = time.perf_counter()
        if any(errors.values()):
            lists["hybrid"], errors["hybrid"] = [], "A component retrieval failed; no hidden fallback"
        else:
            lists["hybrid"] = rrf(lists["semantic"], lists["classification"], search["candidate_limit"], search["result_limit"], search["rrf_k"])
            errors["hybrid"] = None
        elapsed["hybrid"] = elapsed["semantic"] + elapsed["classification"] + (time.perf_counter()-start)*1000
        for mode in MODES:
            results = lists[mode][:search["result_limit"]]
            runs.append(dict(mode=mode, query_id=query["query_id"], results=results,
                             candidates=lists[mode], elapsed_ms=elapsed[mode], error=errors[mode],
                             context=[dict(memory_id=r["memory_id"], text=store.original_text(r["memory_id"])) for r in results]))
    write(output / "rankings.json", runs)
    write(output / "metrics.json", evaluate(benchmark, runs))
    write(output / "run.json", dict(created_at=now(), status="technically_valid" if not any(r["error"] for r in runs) else "diagnostic",
          schema=args.schema, frozen_manifest_sha256=digest(Path(args.frozen)/"manifest.json"),
          prepared_manifest_sha256=digest(prepared/"prepared-manifest.json"),
          timing="Cached vector SQL only; hybrid includes both SQL durations plus fusion. Excludes generation, embeddings, insertion and context loading. Single pass, no performance claim.",
          outputs={name: digest(output/name) for name in ("rankings.json", "metrics.json")}))
    store.close()
    print(json.dumps(read(output / "metrics.json"), ensure_ascii=False, indent=2))


def recompute(args):
    from metrics import evaluate
    write(args.out, evaluate(read(args.benchmark), read(args.rankings)))
    print(f"Metrics recalculated without model calls: {args.out}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest="command", required=True)
    p = commands.add_parser("smoke"); p.set_defaults(func=smoke)
    p.add_argument("--schema", required=True); p.add_argument("--out", required=True)
    p = commands.add_parser("freeze"); p.set_defaults(func=freeze)
    p.add_argument("--smoke", required=True); p.add_argument("--out", required=True)
    p = commands.add_parser("prepare"); p.set_defaults(func=prepare)
    p.add_argument("--frozen", required=True); p.add_argument("--out", required=True)
    p = commands.add_parser("evaluate"); p.set_defaults(func=evaluate_run)
    for flag in ("--frozen", "--prepared", "--out", "--schema"):
        p.add_argument(flag, required=True)
    p = commands.add_parser("recompute"); p.set_defaults(func=recompute)
    for flag in ("--benchmark", "--rankings", "--out"):
        p.add_argument(flag, required=True)
    args = parser.parse_args()
    args.func(args)


if __name__ == "__main__":
    main()
