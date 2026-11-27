"""Tests the existing CLI, SQL adapter and evidence checks; never modifies frozen artifacts.

Model doubles below exercise orchestration/failure paths only. SQL replay uses
the real PgVectorStore with saved model vectors in an isolated hcr_* database.
"""
import copy
import json
import os
from pathlib import Path
import sys
from types import SimpleNamespace
from unittest.mock import patch
import uuid

import pytest

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "scripts/hcr"))
import adapter
import run
import present
import verify_saved_results
from classification import ClassificationError, classify
from ranking import aggregate_max, rank_scores, rrf


def test_historical_evidence_and_presentation_commands(tmp_path, monkeypatch, capsys):
    output = tmp_path / "audit.json"
    monkeypatch.setattr(sys, "argv", ["verify", "--output", str(output)])
    verify_saved_results.main()
    assert json.loads(output.read_text())["status"] == "PASS"
    for arguments in (
        ["example", "--prepared", str(ROOT / "docs/research/hcr/results/prepared-v2"), "--query", "q01", "--memory", "m01"],
        ["results", "--run", str(ROOT / "docs/research/hcr/results/run-v2"), "--query", "q01"],
        ["metrics", "--run", str(ROOT / "docs/research/hcr/results/run-v2"), "--categories"],
    ):
        monkeypatch.setattr(sys, "argv", ["present", *arguments])
        present.main()
    monkeypatch.setattr(sys, "argv", ["present", "results", "--run", str(ROOT / "docs/research/hcr/results/run-v2"), "--query", "missing"])
    with pytest.raises(SystemExit):
        present.main()
    assert "SEMANTIC" in capsys.readouterr().out


@pytest.mark.parametrize("operation", [lambda: rank_scores({}, 0), lambda: rank_scores({"x": float("nan")}, 1),
    lambda: aggregate_max([{"memory_id": "x", "score": float("inf")}]), lambda: rrf([], [], constant=-1)])
def test_rank_validation(operation):
    with pytest.raises(ValueError):
        operation()


@pytest.mark.parametrize("metadata", [None, {}, {"raw_response": 4, "model": "m", "usage": {}, "elapsed_ms": 1},
    {"raw_response": '{"classifications":["a","b","c"]}', "model": "", "usage": {}, "elapsed_ms": 1}])
def test_classification_metadata_validation(metadata):
    with pytest.raises(ClassificationError):
        classify(SimpleNamespace(generate=lambda *args: metadata), "prompt", "text")


@pytest.mark.parametrize("dsn,schema,dimension,threshold", [
    ("postgresql://user@remote/hcr_test", "hcr_test", 384, .5),
    ("postgresql://user@localhost/production", "hcr_test", 384, .5),
    ("postgresql://user@localhost/hcr_test", "unsafe;DROP", 384, .5),
    ("postgresql://user@localhost/hcr_test", "hcr_test", 2, .5),
    ("postgresql://user@localhost/hcr_test", "hcr_test", 384, 2),
])
def test_research_database_guards(dsn, schema, dimension, threshold):
    with pytest.raises(ValueError):
        adapter.PgVectorStore(dsn, schema, dimension, threshold)


def test_adapter_input_validation_and_real_chunk_bridge():
    config = run.read(ROOT / "scripts/hcr/protocol.json")
    client = adapter.JarvisAdapter(config)
    for texts, role in [(["x"], "bad"), ([" "], "query")]:
        with pytest.raises(ValueError):
            client.embed(texts, role)
    with pytest.raises(ValueError):
        client.chunk(" ")
    # Real compiled Java chunker through JSON-lines, no model involved.
    assert client.chunk("Short fact") == ["user: Short fact"]
    assert client.chunk("Long sentence. " * 60)
    client.close()
    remote = copy.deepcopy(config)
    remote["generation"]["base_url"] = "http://example.com"
    with pytest.raises(ValueError):
        adapter.JarvisAdapter(remote).generate("prompt", "text")


class ModelFixture:
    """Deterministic model boundary for testing prepare/resume/error handling."""
    fail = False
    def __init__(self, config):
        self.config = config
    def generate(self, prompt, text):
        if self.fail:
            raise RuntimeError("fixture model unavailable")
        return {"raw_response": json.dumps({"classifications": ["topic one", "topic two", "topic three"]}),
                "model": "fixture", "usage": {}, "elapsed_ms": 1}
    def chunk(self, text):
        return ["user: " + text]
    def embed(self, texts, role):
        return [[1.0, 0.0] + [0.0] * 382 for _ in texts]
    def close(self):
        pass


def freeze_fixture(folder, config, memories, queries):
    run.write(folder / "protocol.json", config)
    run.write(folder / "prompts.json", run.read(ROOT / "scripts/hcr/prompts.json"))
    run.write(folder / "memory_inputs.json", memories)
    run.write(folder / "query_inputs.json", queries)
    run.write(folder / "manifest.json", {"sources": {}, "frozen_files": {p.name: run.digest(p) for p in folder.iterdir()}})


def test_prepare_resume_cache_integrity_and_generation_failure(tmp_path, monkeypatch):
    frozen, prepared = tmp_path / "frozen", tmp_path / "prepared"
    config = run.read(ROOT / "scripts/hcr/protocol.json")
    freeze_fixture(frozen, config, [{"memory_id": "m1", "text": "a fact"}], [{"query_id": "q1", "query": "a question"}])
    monkeypatch.setattr(adapter, "JarvisAdapter", ModelFixture)
    args = SimpleNamespace(frozen=frozen, out=prepared)
    run.prepare(args)
    run.verify_prepared(frozen, prepared)
    run.prepare(args)  # Complete cache must not generate again.
    # Resume a valid partial cache: remove only a manifest in this temporary test directory.
    (prepared / "prepared-manifest.json").unlink()
    run.prepare(args)
    (prepared / "prepared-manifest.json").unlink()
    (prepared / "memories/m1.json").write_text("{}")
    with pytest.raises(ValueError, match="modified partial cache"):
        run.prepare(args)
    monkeypatch.setattr(ModelFixture, "fail", True)
    failed = tmp_path / "failure"
    with pytest.raises(RuntimeError, match="unavailable"):
        run.prepare(SimpleNamespace(frozen=frozen, out=failed))
    assert list((failed / "diagnostics").glob("*.json"))


@pytest.mark.skipif(not os.getenv("HCR_TEST_DSN"), reason="Requires isolated real PostgreSQL")
def test_real_sql_replay_matches_frozen_rankings_and_records_component_failure(tmp_path, monkeypatch):
    original = ROOT / "docs/research/hcr/results"
    frozen, prepared = tmp_path / "frozen", tmp_path / "prepared"
    config = run.read(original / "frozen-v2/protocol.json")
    config["database"]["dsn"] = os.environ["HCR_TEST_DSN"]
    benchmark = run.read(original / "frozen-v2/benchmark.json")
    freeze_fixture(frozen, config, benchmark["memories"], [{"query_id": q["query_id"], "query": q["query"]} for q in benchmark["queries"]])
    run.write(frozen / "benchmark.json", benchmark)
    for kind in ("memories", "queries"):
        for p in (original / "prepared-v2" / kind).glob("*.json"):
            run.write(prepared / kind / p.name, run.read(p))
    run.write(prepared / "provenance.json", {"manifest_sha256": run.digest(frozen / "manifest.json")})
    run.write(prepared / "prepared-manifest.json", {"manifest_sha256": run.digest(frozen / "manifest.json"),
        "files": {str(p.relative_to(prepared)): run.digest(p) for p in prepared.rglob("*.json")}})
    schema = "hcr_stage3_" + uuid.uuid4().hex
    out = tmp_path / "run"
    args = SimpleNamespace(frozen=frozen, prepared=prepared, out=out, schema=schema)
    run.evaluate_run(args)
    actual = run.read(out / "rankings.json")
    expected = run.read(original / "run-v2/rankings.json")
    for a, b in zip(actual, expected):
        assert [h["memory_id"] for h in a["results"]] == [h["memory_id"] for h in b["results"]]
        assert a["context"] == b["context"]
        for left, right in zip(a["results"], b["results"]):
            assert left["score"] == pytest.approx(right["score"], abs=2e-6)
    # Recompute is exercised through its actual CLI entry point.
    monkeypatch.setattr(sys, "argv", ["run", "recompute", "--benchmark", str(frozen / "benchmark.json"),
        "--rankings", str(out / "rankings.json"), "--out", str(tmp_path / "metrics.json")])
    run.main()
    assert run.read(tmp_path / "metrics.json") == run.read(out / "metrics.json")
    # Fault injection at the external SQL boundary tests the documented no-fallback contract.
    with patch.object(adapter.PgVectorStore, "classification", side_effect=RuntimeError("database query failed")):
        run.evaluate_run(SimpleNamespace(frozen=frozen, prepared=prepared, out=tmp_path / "diagnostic", schema=schema))
    diagnostic = run.read(tmp_path / "diagnostic/rankings.json")
    assert all(r["error"] and not r["results"] for r in diagnostic if r["mode"] in ("classification", "hybrid"))


@pytest.mark.skipif(not os.getenv("HCR_TEST_DSN"), reason="Requires isolated real PostgreSQL")
def test_real_store_errors_threshold_and_immutable_representations():
    store = adapter.PgVectorStore(os.environ["HCR_TEST_DSN"], "hcr_errors_" + uuid.uuid4().hex)
    store.initialize()
    v = [1.0] + [0.0] * 383
    try:
        assert store.semantic(v) == []
        with pytest.raises(KeyError):
            store.original_text("missing")
        for action in (lambda: store.semantic(v, 0), lambda: store.classification([v]),
                       lambda: store.save_memory("", "text", ["chunk"], [v])):
            with pytest.raises(ValueError):
                action()
        store.save_memory("m", "text", ["chunk"], [v])
        with pytest.raises(ValueError):
            store.save_memory("m", "text", ["changed"], [v])
        store.save_classifications("m", ["a", "b", "c"], [v] * 3)
        assert store.classification([v] * 3)[0]["score"] == pytest.approx(1.0)
    finally:
        store.close()
