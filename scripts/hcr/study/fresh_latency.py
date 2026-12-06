"""NFR01 measurement: disable the production embedder's per-text LRU as well.

This measurement adapter does not alter frozen quality representations/rankings.
It reuses the actual Jarvis encoder; clearing a cache is not replacing vectors.
"""
import hashlib
from pathlib import Path

from scripts.hcr.adapter import JarvisAdapter
from .cli import DEFAULT_DATA, DEFAULT_WORK, latency, open_store, source_hashes
from .core import PROTOCOL_PATH, Representations, now, read_json, write_json


class UncachedEmbeddingAdapter(JarvisAdapter):
    def embed(self, texts, input_type):
        if self._embedder is not None:
            self._embedder.cache.clear()
        return super().embed(texts, input_type)


def main():
    config = read_json(PROTOCOL_PATH)
    store = open_store('main',config)
    provider = Representations(config,UncachedEmbeddingAdapter(config))
    work = DEFAULT_WORK/'main'
    measurement_manifest = {
        'recorded_at':now(), 'purpose':'NFR01 fresh query measurement; separate from frozen quality comparison',
        'adapter_source_sha256':hashlib.sha256(Path(__file__).read_bytes()).hexdigest(),
        'frozen_quality_source_sha256':source_hashes(),
        'query_and_result_caches':'bypassed', 'embedding_text_LRU':'cleared before EVERY embedding batch',
        'model_weights':'warm, retained in memory', 'provider_calls':'actual local Ollama calls; no saved descriptions',
        'concurrency':1, 'scheduled_requests':900,
        'correction':'Earlier partial timing attempt bypassed application caches but retained the E5 text LRU; excluded from NFR01.'}
    write_json(work/'fresh-measurement-manifest.json',measurement_manifest)
    try:
        output = latency(read_json(DEFAULT_DATA/'main.json'),store,provider,work)
        summary = read_json(output/'summary.json')
        summary['cache_policy'] = measurement_manifest
        summary['scope'] = 'fresh end-to-end generation, actual E5 encoding, SQL and source resolution; warm weights; query/result/text-embedding caches disabled'
        write_json(output/'summary.json',summary)
        write_json(output/'measurement-manifest.json',measurement_manifest)
    finally:
        provider.close();store.close()


if __name__ == '__main__':
    main()
