import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

import run


class ProvenanceTest(unittest.TestCase):
    def test_modified_frozen_input_fails(self):
        with tempfile.TemporaryDirectory() as name:
            folder = Path(name)
            run.write(folder / "protocol.json", {})
            run.write(folder / "prompts.json", {})
            run.write(folder / "manifest.json", {
                "frozen_files": {"protocol.json": run.digest(folder/"protocol.json")}, "sources": {}})
            run.verify_frozen(folder)
            (folder / "protocol.json").write_text('{"changed":true}')
            with self.assertRaisesRegex(ValueError, "Frozen input changed"):
                run.verify_frozen(folder)

    def test_prepared_requires_exact_members_and_unchanged_vectors(self):
        with tempfile.TemporaryDirectory() as name:
            root = Path(name)
            frozen, prepared = root / "frozen", root / "prepared"
            run.write(frozen / "manifest.json", {})
            run.write(frozen / "memory_inputs.json", [{"memory_id": "m01"}])
            run.write(frozen / "query_inputs.json", [{"query_id": "q01"}])
            run.write(prepared / "provenance.json", {})
            run.write(prepared / "memories/m01.json", {"embedding": [1, 0]})
            run.write(prepared / "queries/q01.json", {"embedding": [0, 1]})
            manifest = {"manifest_sha256": run.digest(frozen / "manifest.json"),
                        "files": {p: run.digest(prepared/p) for p in (
                            "provenance.json", "memories/m01.json", "queries/q01.json")}}
            run.write(prepared / "prepared-manifest.json", manifest)
            run.verify_prepared(frozen, prepared)
            (prepared / "memories/m01.json").write_text('{"embedding":[0,1]}')
            with self.assertRaisesRegex(ValueError, "Saved representation changed"):
                run.verify_prepared(frozen, prepared)
            manifest["files"].pop("memories/m01.json")
            (prepared / "prepared-manifest.json").write_text(json.dumps(manifest))
            with self.assertRaisesRegex(ValueError, "exactly"):
                run.verify_prepared(frozen, prepared)

    def test_source_drift_fails_before_retrieval(self):
        with tempfile.TemporaryDirectory() as name:
            root = Path(name)
            (root / "source.py").write_text("before")
            run.write(root / "manifest.json", {
                "frozen_files": {}, "sources": {"source.py": run.digest(root/"source.py")}})
            (root / "source.py").write_text("after")
            with patch.object(run, "ROOT", root):
                with self.assertRaisesRegex(ValueError, "Frozen source changed"):
                    run.verify_frozen(root)


if __name__ == "__main__":
    unittest.main()
