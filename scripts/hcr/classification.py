"""Strict classification generation through the existing Jarvis adapter.

The caller passes one memory or one query, never benchmark labels or a second
input. The caller persists the returned record alongside its memory/query ID.
There is deliberately no repair, retry, lexical substitute, or fallback model.
"""

from __future__ import annotations

import hashlib
import json
import math
from typing import Any


class ClassificationError(ValueError):
    """Malformed model response, preserving diagnostics for the run artifact."""

    def __init__(self, message: str, response: Any):
        self.response = response
        raw = response.get("raw_response") if isinstance(response, dict) else response
        super().__init__(f"Classification generation failed: {message}; raw_response={raw!r}")


def _unique_object(pairs: list[tuple[str, Any]]) -> dict[str, Any]:
    result: dict[str, Any] = {}
    for key, value in pairs:
        if key in result:
            raise ValueError(f"duplicate JSON key {key!r}")
        result[key] = value
    return result


def classify(adapter: Any, system_prompt: str, text: str) -> dict[str, Any]:
    """Generate and validate exactly three distinct, nonempty descriptions.

    adapter.generate(system_prompt, text) must return a dictionary containing
    raw_response (a JSON string), model, usage, and elapsed_ms. Only surrounding
    description whitespace is normalized; markdown and malformed JSON fail.
    """
    if not isinstance(system_prompt, str) or not system_prompt.strip():
        raise ValueError("system_prompt must be a nonempty string")
    if not isinstance(text, str) or not text.strip():
        raise ValueError("classification input must be a nonempty string")
    response = adapter.generate(system_prompt, text)
    required = {"raw_response", "model", "usage", "elapsed_ms"}
    if not isinstance(response, dict) or not required.issubset(response):
        raise ClassificationError("adapter response lacks generation metadata", response)
    raw = response["raw_response"]
    if not isinstance(raw, str):
        raise ClassificationError("raw_response must be a JSON string", response)
    try:
        payload = json.loads(raw, object_pairs_hook=_unique_object)
    except (ValueError, TypeError) as exc:
        raise ClassificationError(f"expected strict JSON: {exc}", response) from exc
    if not isinstance(payload, dict) or set(payload) != {"classifications"}:
        raise ClassificationError("expected only the 'classifications' object key", response)
    descriptions = payload["classifications"]
    if not isinstance(descriptions, list) or len(descriptions) != 3:
        raise ClassificationError("expected exactly three classifications", response)
    if any(not isinstance(value, str) or not value.strip() for value in descriptions):
        raise ClassificationError("all three classifications must be nonempty strings", response)
    descriptions = [value.strip() for value in descriptions]
    if len(set(descriptions)) != 3:
        raise ClassificationError("duplicate classifications after trimming whitespace", response)
    model, elapsed_ms = response["model"], response["elapsed_ms"]
    if not isinstance(model, str) or not model.strip():
        raise ClassificationError("model metadata must be a nonempty string", response)
    if (isinstance(elapsed_ms, bool) or not isinstance(elapsed_ms, (int, float))
            or not math.isfinite(elapsed_ms) or elapsed_ms < 0):
        raise ClassificationError("elapsed_ms metadata must be a finite nonnegative number", response)
    return {
        "classifications": descriptions,
        "raw_response": raw,
        "model": model,
        "usage": response["usage"],
        "elapsed_ms": elapsed_ms,
        "input_sha256": hashlib.sha256(text.encode("utf-8")).hexdigest(),
        "prompt_sha256": hashlib.sha256(system_prompt.encode("utf-8")).hexdigest(),
    }
