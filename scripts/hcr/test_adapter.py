"""Real pgvector checks use only uniquely named synthetic schemas.

HCR_TEST_DSN=postgresql://hcr:hcr_local_only@127.0.0.1:15432/hcr_experiment \
    .venv-hcr/bin/python -m unittest scripts.hcr.test_adapter -v
"""
import math
import os
import hashlib
import io
import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch
import uuid

from scripts.hcr.adapter import JarvisAdapter, PgVectorStore, _vector


def vec(x, y=0):
    return [x, y] + [0.0] * 382


class VectorValidationTests(unittest.TestCase):
    def test_invalid_vectors_are_rejected(self):
        for value in ([1], vec(0), vec(math.nan), vec(math.inf)):
            with self.subTest(value=value[:2]), self.assertRaises(ValueError):
                _vector(value, 384)


class ProvenanceTests(unittest.TestCase):
    def test_stale_java_source_is_rejected(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            source = root / "Example.java"
            source.write_text("original source")
            manifest = root / "target/hcr/java/build-manifest.json"
            manifest.parent.mkdir(parents=True)
            manifest.write_text(json.dumps({"source_sha256": {
                "Example.java": hashlib.sha256(source.read_bytes()).hexdigest()}}))
            with patch("scripts.hcr.adapter.ROOT", root):
                adapter = JarvisAdapter({})
                adapter._verify_bridge_sources()
                source.write_text("modified source")
                with self.assertRaisesRegex(RuntimeError, "Stale Java bridge"):
                    adapter._verify_bridge_sources()

    def test_digest_drift_blocks_generation_before_client_call(self):
        adapter = self.adapter()
        tags = io.BytesIO(json.dumps({"models": [{"name": "test-model", "digest": "wrong"}]}).encode())
        with patch("scripts.hcr.adapter.urlopen", return_value=tags), patch.object(adapter, "_bridge_call") as bridge:
            with self.assertRaisesRegex(RuntimeError, "digest differs"):
                adapter.generate("system", "text")
            bridge.assert_not_called()

    def test_model_digest_checked_once_and_response_model_enforced(self):
        adapter = self.adapter()
        tags = io.BytesIO(json.dumps({"models": [{"name": "test-model", "digest": "expected"}]}).encode())
        with patch("scripts.hcr.adapter.urlopen", return_value=tags) as probe, patch.object(
            adapter, "_bridge_call", return_value={"model": "test-model", "raw_response": "response"}
        ) as bridge:
            self.assertEqual(adapter.generate("system", "text")["raw_response"], "response")
            adapter.generate("system", "another")
            self.assertEqual(probe.call_count, 1)
            bridge.return_value = {"model": "changed-model"}
            with self.assertRaisesRegex(RuntimeError, "response model differs"):
                adapter.generate("system", "third")

    def test_structured_format_is_forwarded_exactly_from_protocol(self):
        adapter = self.adapter()
        adapter._generation_verified = True
        response_format = {"type": "json_schema", "json_schema": {
            "name": "classifications", "strict": True, "schema": {
                "type": "object", "properties": {"classifications": {
                    "type": "array", "items": {"type": "string"}, "minItems": 3, "maxItems": 3}},
                "required": ["classifications"], "additionalProperties": False}}}
        adapter.config["generation"]["response_format"] = response_format
        with patch.object(adapter, "_bridge_call", return_value={"model": "test-model"}) as bridge:
            adapter.generate("system", "text")
            self.assertEqual(bridge.call_args.args[0]["response_format"], response_format)
        adapter.config["generation"]["response_format"] = "json_schema"
        with patch.object(adapter, "_bridge_call") as bridge:
            with self.assertRaisesRegex(ValueError, "explicit JSON object"):
                adapter.generate("system", "text")
            bridge.assert_not_called()

    @staticmethod
    def adapter():
        return JarvisAdapter({"generation": {
            "base_url": "http://127.0.0.1:11434", "model": "test-model", "model_digest": "expected",
            "max_tokens": 256, "temperature": 0.0, "timeout_seconds": 300}})


@unittest.skipUnless(os.environ.get("HCR_TEST_DSN"), "Set HCR_TEST_DSN for isolated PostgreSQL checks")
class PgVectorTests(unittest.TestCase):
    def setUp(self):
        self.store = PgVectorStore(os.environ["HCR_TEST_DSN"], "hcr_test_" + uuid.uuid4().hex)
        self.store.initialize()

    def tearDown(self):
        self.store.close()

    def test_aggregate_chunks_before_unique_limit_and_recover_original(self):
        self.store.save_memory("m2", "Second original", ["part"], [vec(0.8, 0.6)])
        self.store.save_memory("m1", "First original", ["part 1", "part 2"], [vec(1), vec(1)])
        result = self.store.semantic(vec(1), limit=2)
        self.assertEqual([r["memory_id"] for r in result], ["m1", "m2"])
        self.assertEqual([r["rank"] for r in result], [1, 2])
        self.assertAlmostEqual(result[1]["score"], 0.8, places=6)
        self.assertEqual(self.store.original_text("m1"), "First original")

    def test_ties_have_stable_id_order_and_threshold_filters(self):
        for memory_id, vector in (("z", vec(1)), ("a", vec(1)), ("negative", vec(-1)), ("orthogonal", vec(0, 1))):
            self.store.save_memory(memory_id, memory_id, [memory_id], [vector])
        self.assertEqual([r["memory_id"] for r in self.store.semantic(vec(1))], ["a", "z"])

    def test_classification_maximum_covers_all_nine_pairs(self):
        for memory_id in ("m1", "m2"):
            self.store.save_memory(memory_id, memory_id, [memory_id], [vec(1)])
        self.store.save_classifications("m1", ["one", "two", "three"], [vec(-1), vec(0, -1), vec(0, 1)])
        self.store.save_classifications("m2", ["one", "two", "three"], [vec(0.8, 0.6)] * 3)
        result = self.store.classification([vec(1), vec(1), vec(0, 1)], limit=2)
        self.assertEqual([r["memory_id"] for r in result], ["m1", "m2"])
        self.assertAlmostEqual(result[0]["score"], 1.0)
        self.assertAlmostEqual(result[1]["score"], 0.8, places=6)

    def test_rerun_is_idempotent_and_changed_content_rejected(self):
        for _ in range(2):
            self.store.save_memory("m1", "original", ["chunk"], [vec(1)])
            self.store.save_classifications("m1", ["one", "two", "three"], [vec(1)] * 3)
        self.assertEqual(self.store.connection.execute("SELECT COUNT(*) FROM memory_chunk").fetchone()[0], 1)
        with self.assertRaises(ValueError):
            self.store.save_memory("m1", "changed", ["chunk"], [vec(1)])
        with self.assertRaises(ValueError):
            self.store.save_classifications("m1", ["one", "two", "changed"], [vec(1)] * 3)

    def test_classification_validation_precedes_write(self):
        self.store.save_memory("m1", "original", ["chunk"], [vec(1)])
        for texts in (["same", "same", "different"], ["same", " same ", "different"], ["", "two", "three"], ["one"]):
            with self.subTest(texts=texts), self.assertRaises(ValueError):
                self.store.save_classifications("m1", texts, [vec(1)] * 3)
        self.assertEqual(self.store.connection.execute("SELECT COUNT(*) FROM hcr_classification").fetchone()[0], 0)


if __name__ == "__main__":
    unittest.main()
