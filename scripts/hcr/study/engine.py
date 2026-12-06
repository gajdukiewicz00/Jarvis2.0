"""One query contract for CLI, cached evaluation and fresh-query measurement."""
import time

from .core import (DeadlineExceeded, InvalidData, MODES, ProviderFailure, deadline, digest,
                   validate_text, validate_query_representation)


class SearchEngine:
    def __init__(self, store, representations):
        self.store = store
        self.representations = representations

    def search(self, query, mode, fresh=False, frozen=None, namespace=None):
        start = time.monotonic()
        mode = 'hybrid' if mode == 'fusion' else mode
        response = {'mode': mode, 'namespace': self.store.namespace, 'status': 'error', 'hits': [],
                    'branch_candidates': {}, 'cache_status': 'bypass' if fresh else 'miss',
                    'config_hash': self.store.config_hash, 'error_type': None}
        try:
            with deadline(self.store.config['evaluation']['fresh_query_timeout_seconds']):
                self.store.authorize(namespace)
                validate_text(query)
                if mode not in MODES:
                    raise InvalidData('Unknown mode')
                self.store.ready()
                key = digest({'query': query, 'mode': mode, 'config': self.store.config_hash})
                cached = None if fresh or frozen is not None else self.store.cache_get(key, 'result')
                if cached is not None:
                    response.update(cached, cache_status='result_hit')
                else:
                    qkey = digest({'query': query, 'kind': 'query_' + mode, 'config': self.store.config_hash})
                    representation = frozen
                    if representation is not None and representation.get('status') == 'query_error':
                        if mode == 'semantic' and 'semantic' in representation:
                            representation = representation['semantic']
                        else:
                            raise ProviderFailure('Frozen query preparation failed for the requested mode')
                    if representation is None and not fresh:
                        representation = self.store.cache_get(qkey, 'query')
                        if representation is not None:
                            response['cache_status'] = 'query_hit'
                    if representation is None:
                        representation = self.representations.query(query, mode)
                        if not fresh:
                            self.store.cache_put(qkey, 'query', representation)
                    validate_query_representation(representation, query, mode, self.store.config_hash)
                    response.update(self.store.retrieve(query, mode, representation), status='success',
                                    query_descriptions=representation.get('descriptions'),
                                    query_provenance=representation.get('provenance'),
                                    representation_elapsed_ms=representation.get('elapsed_ms', 0))
                    if frozen is not None:
                        response['cache_status'] = 'frozen_representations'
                    if not fresh:
                        self.store.cache_put(key, 'result', response)
        except Exception as error:
            if isinstance(error, DeadlineExceeded):
                self.representations.abort()
            response.update(status='error', hits=[], branch_candidates={},
                            error_type=getattr(error, 'code', type(error).__name__),
                            error_message=str(error) if isinstance(error, (InvalidData, DeadlineExceeded)) else 'Requested mode failed; no fallback was used')
        response['elapsed_ms'] = (time.monotonic() - start) * 1000
        return response
