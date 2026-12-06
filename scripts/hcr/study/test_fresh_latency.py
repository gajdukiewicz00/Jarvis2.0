"""Regression: disabling result caches alone is insufficient for NFR01."""
from .core import PROTOCOL_PATH, read_json
from .fresh_latency import UncachedEmbeddingAdapter
from .test_core import unit_vector


def test_actual_embedding_batch_is_called_again_after_text_lru_is_cleared():
    class EncoderDouble:
        def __init__(self):
            self.cache={}
            self.encodes=0

        def embed_batch(self,texts,input_type):
            result=[]
            for text in texts:
                key=(text,input_type)
                if key not in self.cache:
                    self.encodes+=1
                    self.cache[key]=unit_vector()
                result.append(self.cache[key])
            return result

    adapter=UncachedEmbeddingAdapter(read_json(PROTOCOL_PATH))
    encoder=EncoderDouble();adapter._embedder=encoder
    assert adapter.embed(['same question'],'query')==[unit_vector()]
    assert adapter.embed(['same question'],'query')==[unit_vector()]
    assert encoder.encodes==2
