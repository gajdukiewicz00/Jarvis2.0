"""Local research adapter reusing Jarvis's embedding and Java model clients.

This is the controlled semantic core, not MemoryService.search's production
mixture of vector retrieval, fallback lexical ranking, and memory-note RRF.
"""
from __future__ import annotations

import importlib
import importlib.util
import hashlib
import json
import math
from pathlib import Path
import re
import subprocess
import sys
import threading
from urllib.parse import urlparse
from urllib.request import urlopen
import uuid

ROOT = Path(__file__).resolve().parents[2]


def _vector(value, dimension):
    if len(value) != dimension or not all(math.isfinite(float(x)) for x in value):
        raise ValueError(f"Expected {dimension} finite embedding coordinates")
    if not any(float(x) != 0 for x in value):
        raise ValueError("Zero embeddings do not define cosine similarity")
    return "[" + ",".join(str(float(x)) for x in value) + "]"


class JarvisAdapter:
    def __init__(self, config: dict):
        self.config = config
        self._embedder = None
        self._bridge = None
        self._bridge_log = None
        self._lock = threading.Lock()
        self._generation_verified = False

    def _verify_bridge_sources(self):
        manifest_path = ROOT / "target/hcr/java/build-manifest.json"
        if not manifest_path.is_file():
            raise RuntimeError("Missing Java build manifest; run scripts/hcr/build-bridge.sh")
        manifest = json.loads(manifest_path.read_text())
        for relative_path, expected in manifest["source_sha256"].items():
            source = ROOT / relative_path
            if not source.is_file() or hashlib.sha256(source.read_bytes()).hexdigest() != expected:
                raise RuntimeError(f"Stale Java bridge source: {relative_path}; rebuild before running")

    def _bridge_call(self, payload: dict) -> dict:
        with self._lock:
            if self._bridge is None:
                cp_file = ROOT / "target/hcr/java/classpath.txt"
                if not cp_file.is_file():
                    raise RuntimeError("Run scripts/hcr/build-bridge.sh first")
                self._verify_bridge_sources()
                self._bridge_log = (cp_file.parent / "bridge-runtime.log").open("a")
                self._bridge = subprocess.Popen(
                    ["java", "-cp", cp_file.read_text().strip(), "JarvisBridge"],
                    stdin=subprocess.PIPE, stdout=subprocess.PIPE,
                    stderr=self._bridge_log, text=True, encoding="utf-8", cwd=ROOT,
                )
            self._bridge.stdin.write(json.dumps(payload, ensure_ascii=False) + "\n")
            self._bridge.stdin.flush()
            raw = self._bridge.stdout.readline()
            if not raw:
                raise RuntimeError("Jarvis Java bridge exited; see target/hcr/java/bridge-runtime.log")
            try:
                response = json.loads(raw)
            except json.JSONDecodeError as exc:
                raise RuntimeError(f"Jarvis Java bridge returned invalid JSON: {raw[:300]}") from exc
            if response.get("error"):
                raise RuntimeError(f"Jarvis Java bridge: {response['error']}")
            return response

    def chunk(self, text: str) -> list[str]:
        if not text.strip():
            raise ValueError("Memory text must not be blank")
        cfg = self.config["chunking"]
        return self._bridge_call({
            "op": "chunk", "text": text, "chunk_size": cfg["size"],
            "overlap": cfg["overlap"], "min_size": cfg["min_size"],
        })["chunks"]

    def embed(self, texts: list[str], input_type: str) -> list[list[float]]:
        if input_type not in ("query", "passage"):
            raise ValueError("input_type must be query or passage")
        if any(not text.strip() for text in texts):
            raise ValueError("Embedding input must not be blank")
        if self._embedder is None:
            from huggingface_hub import snapshot_download
            import torch

            cfg = self.config["embedding"]
            torch.set_num_threads(cfg.get("cpu_threads", 4))
            model_path = snapshot_download(
                cfg["model_name"], revision=cfg["model_revision"], local_files_only=True,
            )
            package = "hcr_jarvis_embedding"
            if package not in sys.modules:
                app_dir = ROOT / "apps/embedding-service-py/app"
                spec = importlib.util.spec_from_file_location(
                    package, app_dir / "__init__.py", submodule_search_locations=[str(app_dir)]
                )
                module = importlib.util.module_from_spec(spec)
                sys.modules[package] = module
                spec.loader.exec_module(module)
            production_config = importlib.import_module(package + ".config").config
            production_config.MODEL_NAME = model_path
            production_config.EMBEDDING_DIM = cfg["dimension"]
            production_config.MAX_TEXT_LENGTH = cfg["max_text_length"]
            production_config.MAX_BATCH_SIZE = cfg["max_batch_size"]
            embedder_module = importlib.import_module(package + ".embedder")
            self._embedder = embedder_module.Embedder()
            self._embedder.load()
            if self._embedder.embedding_dim != cfg["dimension"]:
                raise RuntimeError("Actual embedding dimension differs from frozen protocol")
        result = self._embedder.embed_batch(texts, input_type=input_type)
        if len(result) != len(texts):
            raise RuntimeError("Embedding client returned the wrong number of vectors")
        for vector in result:
            _vector(vector, self.config["embedding"]["dimension"])
        return result

    def generate(self, system_prompt: str, text: str) -> dict:
        cfg = self.config["generation"]
        parsed = urlparse(cfg["base_url"])
        if parsed.scheme != "http" or parsed.hostname not in ("localhost", "127.0.0.1", "::1"):
            raise ValueError("The experiment only permits a local, unpaid generation endpoint")
        if not self._generation_verified:
            with urlopen(cfg["base_url"].rstrip("/") + "/api/tags", timeout=15) as response:
                tags = json.load(response)["models"]
            matching = [tag for tag in tags if tag["name"] == cfg["model"]]
            if len(matching) != 1 or matching[0]["digest"] != cfg["model_digest"]:
                raise RuntimeError("Local generation model digest differs from the frozen protocol")
            self._generation_verified = True
        request = {
            "op": "generate", "base_url": cfg["base_url"], "model": cfg["model"],
            "system": system_prompt, "text": text, "max_tokens": cfg["max_tokens"],
            "temperature": cfg["temperature"], "timeout_ms": int(cfg["timeout_seconds"] * 1000),
        }
        if "response_format" in cfg:
            if not isinstance(cfg["response_format"], dict):
                raise ValueError("generation.response_format must be an explicit JSON object")
            request["response_format"] = cfg["response_format"]
        result = self._bridge_call(request)
        if result.get("model") != cfg["model"]:
            raise RuntimeError("Generation response model differs from the frozen protocol")
        return result

    def close(self):
        if self._bridge is not None:
            self._bridge.stdin.close()
            try:
                self._bridge.wait(timeout=5)
            except subprocess.TimeoutExpired:
                self._bridge.terminate()
                self._bridge.wait(timeout=5)
            self._bridge.stdout.close()
            self._bridge_log.close()
            self._bridge = None


class PgVectorStore:
    def __init__(self, dsn: str, schema: str, dimension: int = 384, min_similarity: float = 0.5):
        import psycopg
        from psycopg import sql
        from psycopg.conninfo import conninfo_to_dict

        connection_info = conninfo_to_dict(dsn)
        if connection_info.get("host") not in ("127.0.0.1", "localhost", "::1"):
            raise ValueError("Experiment PostgreSQL must use an explicit loopback host")
        if not connection_info.get("dbname", "").startswith("hcr_"):
            raise ValueError("Refusing a database without hcr_ synthetic-experiment prefix")
        if not re.fullmatch(r"hcr_[a-z0-9_]{1,55}", schema):
            raise ValueError("Experiment schema must have an hcr_ prefix and safe lowercase name")
        if dimension != 384:
            raise ValueError("This experiment retains Jarvis's vector(384) schema")
        if not -1 <= min_similarity <= 1:
            raise ValueError("min_similarity must be in [-1, 1]")
        self.connection = psycopg.connect(dsn, autocommit=True)
        actual_db = self.connection.execute("SELECT current_database()").fetchone()[0]
        if not actual_db.startswith("hcr_"):
            self.connection.close()
            raise ValueError("Refusing a database without hcr_ synthetic-experiment prefix")
        self.schema, self.dimension, self.min_similarity = schema, dimension, min_similarity
        self._sql = sql

    def initialize(self):
        sql = self._sql
        with self.connection.transaction():
            self.connection.execute("CREATE EXTENSION IF NOT EXISTS vector")
            self.connection.execute(sql.SQL("CREATE SCHEMA IF NOT EXISTS {}").format(sql.Identifier(self.schema)))
            self.connection.execute(sql.SQL("SET search_path TO {}, public").format(sql.Identifier(self.schema)))
            self.connection.execute((Path(__file__).with_name("schema.sql")).read_text())

    def save_memory(self, memory_id: str, text: str, chunks: list[str], embeddings: list[list[float]]):
        if not memory_id or not text.strip() or not chunks or any(not c.strip() for c in chunks) or len(chunks) != len(embeddings):
            raise ValueError("Memory requires an id, original text, and aligned nonempty chunks/embeddings")
        vectors = [_vector(vector, self.dimension) for vector in embeddings]
        message_id = uuid.uuid5(uuid.NAMESPACE_URL, self.schema + ":memory:" + memory_id)
        with self.connection.transaction():
            existing = self.connection.execute(
                "SELECT c.content FROM hcr_memory m JOIN conversation_message c "
                "ON c.id=m.source_message_id WHERE m.memory_id=%s", (memory_id,),
            ).fetchone()
            if existing:
                stored = self.connection.execute(
                    "SELECT chunk_text, embedding::text FROM memory_chunk WHERE %s=ANY(source_message_ids) ORDER BY (metadata->>'chunk_index')::int",
                    (message_id,),
                ).fetchall()
                if existing[0] != text or len(stored) != len(chunks) or any(
                    row[0] != chunk or any(abs(a - b) > 1e-6 for a, b in zip(json.loads(row[1]), vector))
                    for row, chunk, vector in zip(stored, chunks, embeddings)
                ):
                    raise ValueError(f"Stored memory {memory_id} differs; use a new experimental schema")
                return
            self.connection.execute(
                "INSERT INTO conversation_message(id,user_id,session_id,role,content) VALUES (%s,%s,%s,'user',%s)",
                (message_id, "hcr-synthetic", self.schema, text),
            )
            self.connection.execute("INSERT INTO hcr_memory VALUES (%s,%s)", (memory_id, message_id))
            for index, (chunk, vector) in enumerate(zip(chunks, vectors)):
                self.connection.execute(
                    "INSERT INTO memory_chunk(id,user_id,source_message_ids,chunk_text,embedding,metadata) "
                    "VALUES (%s,%s,%s,%s,%s::vector,%s::jsonb)",
                    (uuid.uuid5(message_id, str(index)), "hcr-synthetic", [message_id], chunk,
                     vector, json.dumps({"chunk_index": index})),
                )

    def save_classifications(self, memory_id: str, texts: list[str], embeddings: list[list[float]]):
        if len(texts) != 3 or len(embeddings) != 3 or any(not t.strip() for t in texts) or len({t.strip() for t in texts}) != 3:
            raise ValueError("Exactly three nonblank, distinct classifications and embeddings required")
        vectors = [_vector(vector, self.dimension) for vector in embeddings]
        with self.connection.transaction():
            existing = self.connection.execute(
                "SELECT description,embedding::text FROM hcr_classification WHERE memory_id=%s ORDER BY classification_index",
                (memory_id,),
            ).fetchall()
            if existing:
                if len(existing) != 3 or any(
                    row[0] != text or any(abs(a - b) > 1e-6 for a, b in zip(json.loads(row[1]), vector))
                    for row, text, vector in zip(existing, texts, embeddings)
                ):
                    raise ValueError(f"Stored classifications for {memory_id} differ; use a new schema")
                return
            for index, (text, vector) in enumerate(zip(texts, vectors)):
                self.connection.execute("INSERT INTO hcr_classification VALUES (%s,%s,%s,%s::vector)",
                                        (memory_id, index, text, vector))

    @staticmethod
    def _rank(rows):
        return [{"memory_id": memory_id, "rank": index, "score": float(score)}
                for index, (memory_id, score) in enumerate(rows, start=1)]

    def semantic(self, query_vector: list[float], limit: int = 10) -> list[dict]:
        if limit < 1:
            raise ValueError("limit must be positive")
        rows = self.connection.execute(
            "WITH scores AS (SELECT m.memory_id, MAX(1-(c.embedding <=> %s::vector)) AS score "
            "FROM memory_chunk c JOIN hcr_memory m ON m.source_message_id=ANY(c.source_message_ids) "
            "GROUP BY m.memory_id) SELECT memory_id,score FROM scores WHERE score >= %s "
            "ORDER BY score DESC,memory_id COLLATE \"C\" ASC LIMIT %s",
            (_vector(query_vector, self.dimension), self.min_similarity, limit),
        ).fetchall()
        return self._rank(rows)

    def classification(self, query_vectors: list[list[float]], limit: int = 10) -> list[dict]:
        if len(query_vectors) != 3 or limit < 1:
            raise ValueError("Classification retrieval requires three query vectors and positive limit")
        vectors = [_vector(vector, self.dimension) for vector in query_vectors]
        rows = self.connection.execute(
            "WITH queries AS (SELECT unnest(%s::text[])::vector AS embedding), scores AS ("
            "SELECT c.memory_id,MAX(1-(c.embedding <=> q.embedding)) AS score "
            "FROM hcr_classification c CROSS JOIN queries q GROUP BY c.memory_id) "
            "SELECT memory_id,score FROM scores WHERE score >= %s "
            "ORDER BY score DESC,memory_id COLLATE \"C\" ASC LIMIT %s",
            (vectors, self.min_similarity, limit),
        ).fetchall()
        return self._rank(rows)

    def original_text(self, memory_id: str) -> str:
        row = self.connection.execute(
            "SELECT c.content FROM hcr_memory m JOIN conversation_message c "
            "ON c.id=m.source_message_id WHERE memory_id=%s", (memory_id,),
        ).fetchone()
        if row is None:
            raise KeyError(memory_id)
        return row[0]

    def close(self):
        self.connection.close()
