"""Study contracts and real Jarvis representations; no labels enter this module."""
from contextlib import contextmanager
from datetime import datetime, timezone
import hashlib
import json
import math
from pathlib import Path
import re
import signal
import time

from scripts.hcr.adapter import JarvisAdapter, _vector
from scripts.hcr.classification import classify

PROTOCOL_PATH = Path(__file__).with_name('protocol.json')
MODES = ('semantic', 'classification', 'hybrid')


def now():
    return datetime.now(timezone.utc).isoformat()


def digest(value):
    return hashlib.sha256(json.dumps(value, sort_keys=True, ensure_ascii=False,
                                    separators=(',', ':'), allow_nan=False).encode()).hexdigest()


def read_json(path):
    return json.loads(Path(path).read_text())


def write_json(path, value):
    path = Path(path)
    path.parent.mkdir(parents=True, exist_ok=True)
    temporary = path.with_suffix(path.suffix + '.tmp')
    temporary.write_text(json.dumps(value, ensure_ascii=False, indent=2, allow_nan=False) + '\n')
    temporary.replace(path)


class StudyError(Exception):
    code = 'study_error'


class InvalidData(StudyError):
    code = 'invalid_data'


class Forbidden(StudyError):
    code = 'forbidden'


class IncompleteIndex(StudyError):
    code = 'incomplete_index'


class ProviderFailure(StudyError):
    code = 'provider_failure'


class DeadlineExceeded(StudyError):
    code = 'timeout'


@contextmanager
def deadline(seconds):
    """POSIX main-thread wall deadline; interrupts blocking provider/SQL reads."""
    def expired(signum, frame):
        raise DeadlineExceeded('Fresh-query wall deadline exceeded')
    old_handler = signal.signal(signal.SIGALRM, expired)
    old_timer = signal.setitimer(signal.ITIMER_REAL, seconds)
    try:
        yield
    finally:
        signal.setitimer(signal.ITIMER_REAL, *old_timer)
        signal.signal(signal.SIGALRM, old_handler)


def validate_id(value):
    if not isinstance(value, str) or not re.fullmatch(r'[a-zA-Z0-9][a-zA-Z0-9_-]{0,95}', value):
        raise InvalidData('ID must contain 1..96 ASCII letters, digits, underscores or hyphens')
    return value


def validate_text(text):
    if not isinstance(text, str) or not text.strip() or len(text) > 16000:
        raise InvalidData('Expected nonblank text of at most 16000 characters')
    return text


def validate_descriptions(texts):
    if not isinstance(texts, list) or len(texts) != 3:
        raise InvalidData('Exactly three descriptions required')
    if any(not isinstance(t, str) or not 1 <= len(t.split()) <= 8 for t in texts):
        raise InvalidData('Descriptions must have 1..8 whitespace-separated words')
    normalized = [' '.join(t.split()) for t in texts]
    if len({t.casefold() for t in normalized}) != 3:
        raise InvalidData('Descriptions must differ after whitespace normalization and casefold')
    return normalized


def validate_protocol(config):
    search = config['search']
    if (search['candidate_limit'], search['result_limit'], search['rrf_k'], search['rrf_weights'], search['ann']) != (20, 5, 60, [1, 1], False):
        raise InvalidData('Study requires exact search, 20 candidates, top five, equal RRF weights and k=60')
    if config['embedding']['dimension'] != 384 or config['classifications']['count'] != 3 or config['classifications']['max_words'] != 8:
        raise InvalidData('Study representation contract mismatch')
    if config['evaluation']['fresh_query_timeout_seconds'] != 30:
        raise InvalidData('Fresh-query deadline must be 30 seconds')


class Representations:
    def __init__(self, config=None, adapter=None):
        self.config = config or read_json(PROTOCOL_PATH)
        validate_protocol(self.config)
        self.config_hash = digest(self.config)
        self.adapter = adapter or JarvisAdapter(self.config)
        self.calls = []

    def describe(self, text, kind):
        validate_text(text)
        prompt = self.config['classifications'][kind + '_prompt']
        attempts = []
        for attempt in range(self.config['generation']['max_attempts']):
            start = time.monotonic()
            result = None
            try:
                attempt_prompt = prompt if attempt == 0 else prompt + '\n' + self.config['classifications']['retry_instruction']
                result = classify(self.adapter, attempt_prompt, text)
                result['classifications'] = validate_descriptions(result['classifications'])
                entry = {'attempt': attempt + 1, 'status': 'ready', 'elapsed_ms': (time.monotonic() - start) * 1000,
                         'usage': result['usage']}
                attempts.append(entry)
                self.calls.append(entry)
                result.update(provider='local Ollama via existing Jarvis LlmClient',
                              model_digest=self.config['generation']['model_digest'],
                              prompt_version=self.config['classifications']['prompt_version'],
                              parameters=self.config['generation'], created_at=now(), status='ready',
                              config_hash=self.config_hash, attempts=attempts)
                return result
            except DeadlineExceeded:
                raise
            except Exception as error:
                entry = {'attempt': attempt + 1, 'status': 'error', 'error_type': type(error).__name__,
                         'elapsed_ms': (time.monotonic() - start) * 1000}
                # Only synthetic model output; connection exceptions are represented by type.
                if isinstance(error, InvalidData):
                    entry['validation_error'] = str(error)
                raw = result if result is not None else getattr(error, 'response', None)
                if isinstance(raw, dict):
                    entry['raw_response'] = raw.get('raw_response')
                    entry['usage'] = raw.get('usage')
                attempts.append(entry)
                self.calls.append(entry)
        failure = ProviderFailure('Classification failed after bounded attempts')
        failure.attempts = attempts
        raise failure

    def memory(self, text):
        validate_text(text)
        start = time.monotonic()
        # JarvisBridge already applies the role prefix, including its short-text fallback.
        chunks = self.adapter.chunk(text) or [self.config['chunking']['role_prefix'] + text]
        vectors = self.adapter.embed(chunks, 'passage')
        classification = self.describe(text, 'memory')
        descriptions = classification['classifications']
        result = {'chunks': chunks, 'content_vectors': vectors, 'descriptions': descriptions,
                  'classification_vectors': self.adapter.embed(descriptions, 'passage'),
                  'provenance': classification, 'config_hash': self.config_hash,
                  'input_hash': digest(text), 'status': 'ready', 'created_at': now(),
                  'elapsed_ms': (time.monotonic() - start) * 1000}
        return result

    def query(self, text, mode):
        validate_text(text)
        if mode not in MODES:
            raise InvalidData('Unknown mode')
        start = time.monotonic()
        result = {'query': text, 'input_hash': digest(text), 'config_hash': self.config_hash,
                  'created_at': now(), 'status': 'ready'}
        if mode in ('semantic', 'hybrid'):
            result['content_vector'] = self.adapter.embed([text], 'query')[0]
        if mode in ('classification', 'hybrid'):
            result['provenance'] = self.describe(text, 'query')
            result['descriptions'] = result['provenance']['classifications']
            result['classification_vectors'] = self.adapter.embed(result['descriptions'], 'query')
        result['elapsed_ms'] = (time.monotonic() - start) * 1000
        return result

    def abort(self):
        # A timed-out JSON-lines reply must never be consumed by the next query.
        bridge = getattr(self.adapter, '_bridge', None)
        if bridge is not None:
            bridge.kill()
            bridge.wait(timeout=2)
            for stream in (bridge.stdin, bridge.stdout, self.adapter._bridge_log):
                stream.close()
            self.adapter._bridge = None

    def close(self):
        self.adapter.close()


def validate_query_representation(representation, text, mode, config_hash):
    if (representation.get('config_hash') != config_hash or representation.get('input_hash') != digest(text)
            or representation.get('status') != 'ready'):
        raise InvalidData('Query representation input/configuration/status mismatch')
    if mode in ('semantic', 'hybrid'):
        _vector(representation['content_vector'], 384)
    if mode in ('classification', 'hybrid'):
        validate_descriptions(representation['descriptions'])
        if len(representation['classification_vectors']) != 3:
            raise InvalidData('Three query vectors required')
        for vector in representation['classification_vectors']:
            _vector(vector, 384)
