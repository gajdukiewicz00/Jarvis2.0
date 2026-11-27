#!/usr/bin/env python3
"""Run the existing embedding worker and memory-service for a loopback-only Stage3 demo.

Requires a built JAR, a running isolated PostgreSQL database and the pinned local
Ollama model. Ctrl-C stops only the two processes created by this command.
"""
import json
import os
from pathlib import Path
import subprocess
import sys
import time
from urllib.request import urlopen
from huggingface_hub import snapshot_download

ROOT = Path(__file__).resolve().parents[2]


def main():
    protocol = json.loads((ROOT / "scripts/hcr/protocol.json").read_text())
    for name in ("SERVICE_JWT_SECRET", "SPRING_DATASOURCE_URL", "SPRING_DATASOURCE_USERNAME", "SPRING_DATASOURCE_PASSWORD"):
        if not os.environ.get(name):
            raise SystemExit(f"Set {name}; see submission/stage3/GETTING_STARTED.md")
    if len(os.environ["SERVICE_JWT_SECRET"].encode()) < 32:
        raise SystemExit("SERVICE_JWT_SECRET must be at least 32 bytes")
    generation = protocol["generation"]
    with urlopen(generation["base_url"] + "/api/tags", timeout=10) as response:
        models = json.load(response)["models"]
    assert any(m["name"] == generation["model"] and m["digest"] == generation["model_digest"] for m in models), "Pinned Ollama model/digest unavailable"
    embedding = protocol["embedding"]
    model_path = snapshot_download(embedding["model_name"], revision=embedding["model_revision"], local_files_only=True)
    env = dict(os.environ, MODEL_NAME=model_path, HF_HUB_OFFLINE="1", OMP_NUM_THREADS="4", MKL_NUM_THREADS="4")
    processes = []
    try:
        processes.append(subprocess.Popen([sys.executable, "-m", "uvicorn", "app.main:app", "--app-dir", str(ROOT / "apps/embedding-service-py"),
            "--host", "127.0.0.1", "--port", "15002"], env=env, cwd=ROOT))
        for _ in range(120):
            if processes[0].poll() is not None:
                raise RuntimeError("Embedding service exited before readiness")
            try:
                with urlopen("http://127.0.0.1:15002/health", timeout=1) as response:
                    if json.load(response)["status"] == "healthy":
                        break
            except OSError:
                time.sleep(1)
        else:
            raise RuntimeError("Embedding readiness timed out")
        env.update(EMBEDDING_SERVICE_URL="http://127.0.0.1:15002", JARVIS_MEMORY_SERVICE_PORT="18093")
        processes.append(subprocess.Popen(["java", "-jar", str(ROOT / "apps/memory-service/target/memory-service-1.0.0.jar"),
            "--server.address=127.0.0.1", "--memory.hcr.llm-url=" + generation["base_url"], "--memory.hcr.model=" + generation["model"],
            "--spring.kafka.listener.auto-startup=false", "--spring.kafka.admin.auto-create=false",
            "--management.tracing.enabled=false",
            "--jarvis.memory.cv.enabled=false", "--jarvis.memory.obsidian.enabled=false", "--jarvis.memory.expiry.enabled=false"], env=env, cwd=ROOT))
        print("Stage3 uses ports 18093 (memory API), 15002 (E5), and existing Ollama :11434. Ctrl-C to stop.", flush=True)
        while all(p.poll() is None for p in processes):
            time.sleep(1)
        raise RuntimeError("A demo process exited unexpectedly; inspect its log")
    except KeyboardInterrupt:
        pass
    finally:
        for process in reversed(processes):
            if process.poll() is None:
                process.terminate()
                try:
                    process.wait(timeout=35)
                except subprocess.TimeoutExpired:
                    process.kill()
                    process.wait()


if __name__ == "__main__":
    main()
