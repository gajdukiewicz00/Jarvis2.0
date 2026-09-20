import hashlib
import json
import unittest

from scripts.hcr.classification import ClassificationError, classify


class FakeAdapter:
    """Format test double only; never used by the experimental runner."""

    def __init__(self, raw):
        self.raw = raw
        self.calls = []

    def generate(self, system_prompt, text):
        self.calls.append((system_prompt, text))
        return {"raw_response": self.raw, "model": "format-test", "usage": 42, "elapsed_ms": 10.0}


class ClassificationTest(unittest.TestCase):
    def test_valid_response_preserves_raw_metadata_and_input_boundary(self):
        raw = '{"classifications":[" хранение ключа ","доступ в мастерскую","организация общих вещей"]}'
        adapter = FakeAdapter(raw)
        record = classify(adapter, "memory prompt", "Только запись памяти")
        self.assertEqual(adapter.calls, [("memory prompt", "Только запись памяти")])
        self.assertEqual(record["classifications"], ["хранение ключа", "доступ в мастерскую", "организация общих вещей"])
        self.assertEqual(record["raw_response"], raw)
        self.assertEqual(record["model"], "format-test")
        self.assertEqual(record["usage"], 42)
        self.assertEqual(record["elapsed_ms"], 10.0)
        self.assertEqual(record["input_sha256"], hashlib.sha256("Только запись памяти".encode()).hexdigest())

    def test_wrong_structure_fails_without_repair_or_retry(self):
        payloads = [
            "not json",
            '```json\n{"classifications":["a","b","c"]}\n```',
            '["a","b","c"]',
            '{"classifications":["a","b"]}',
            '{"classifications":["a","b","c","d"]}',
            '{"classifications":["a"," ","c"]}',
            '{"classifications":["a",null,"c"]}',
            '{"classifications":["a",42,"c"]}',
            '{"classifications":["a","a","c"]}',
            '{"classifications":[" a ","a","c"]}',
            '{"classifications":["a","b","c"],"answer":"leak"}',
            '{"classifications":["a","b","c"],"classifications":["d","e","f"]}',
        ]
        for raw in payloads:
            with self.subTest(raw=raw):
                adapter = FakeAdapter(raw)
                with self.assertRaises(ClassificationError) as raised:
                    classify(adapter, "prompt", "input")
                self.assertEqual(len(adapter.calls), 1)
                self.assertEqual(raised.exception.response["raw_response"], raw)
                self.assertIn("raw_response=", str(raised.exception))

    def test_blank_input_is_rejected_before_generation(self):
        adapter = FakeAdapter("unused")
        with self.assertRaisesRegex(ValueError, "input"):
            classify(adapter, "prompt", " ")
        with self.assertRaisesRegex(ValueError, "prompt"):
            classify(adapter, " ", "input")
        self.assertEqual(adapter.calls, [])

    def test_adapter_failure_propagates_without_retry(self):
        class FailingAdapter:
            def generate(self, system_prompt, text):
                raise RuntimeError("local model unavailable")

        with self.assertRaisesRegex(RuntimeError, "local model unavailable"):
            classify(FailingAdapter(), "prompt", "input")

    def test_invalid_metadata_is_rejected(self):
        raw = json.dumps({"classifications": ["a", "b", "c"]})

        class MetadataAdapter(FakeAdapter):
            def generate(self, system_prompt, text):
                result = super().generate(system_prompt, text)
                result["elapsed_ms"] = -1
                return result

        with self.assertRaisesRegex(ClassificationError, "elapsed_ms"):
            classify(MetadataAdapter(raw), "prompt", "input")


if __name__ == "__main__":
    unittest.main()
