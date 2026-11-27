#!/usr/bin/env python3
"""Executable integration tutorial against the real API. Providers are never replaced here."""
import argparse
import json
import os
from pathlib import Path
from urllib.error import HTTPError
from urllib.request import Request, urlopen
import uuid
from datetime import datetime, timezone
from jsonschema import Draft4Validator
from create_service_token import token
from validate_openapi import SPEC, resolve


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--url", default="http://127.0.0.1:18093")
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    secret = os.environ["SERVICE_JWT_SECRET"]
    spec = json.loads(SPEC.read_text())
    owner = "stage3-demo-" + uuid.uuid4().hex
    evidence = {"started_at": datetime.now(timezone.utc).isoformat(), "owner": owner, "api": args.url,
                "scope": "Live HTTP, database and configured model providers; synthetic records only", "calls": []}
    args.output.parent.mkdir(parents=True, exist_ok=True)
    if args.output.exists():
        raise SystemExit("Refusing to overwrite prior smoke evidence")

    def call(method, suffix, body, expected, schema=None, user=owner):
        headers = {"Content-Type": "application/json", "X-Service-Token": token(secret), "X-User-Id": user}
        data = None if body is None else json.dumps(body, ensure_ascii=False).encode()
        request = Request(args.url + "/api/v1/memory/hcr" + suffix, data=data, headers=headers, method=method)
        try:
            response = urlopen(request, timeout=360)
        except HTTPError as error:
            response = error
        with response:
            raw = response.read().decode()
            result = json.loads(raw) if raw else None
            evidence["calls"].append({"method": method, "path": suffix, "request": body,
                                      "status": response.status, "response": result})
            assert response.status == expected, (response.status, result)
        if schema:
            Draft4Validator(resolve({"$ref": "#/components/schemas/" + schema}, spec)).validate(result)
        return result

    try:
        original = "Запасной ключ от мастерской лежит в зелёной коробке на верхней полке шкафа."
        call("POST", "/memories", {"memory_id": "tutorial-key", "text": original}, 201, "Memory")
        call("POST", "/memories", {"memory_id": "tutorial-choir", "text": "Репетиция школьного хора состоится в четверг вечером в большом зале."}, 201, "Memory")
        for mode in ("semantic", "classification", "hybrid"):
            result = call("POST", "/search", {"query": "Где находится запасной ключ от мастерской?", "mode": mode, "top_k": 5}, 200, "SearchResponse")
            hits = result["results"]
            assert hits and hits[0]["memory_id"] == "tutorial-key", result
            assert hits[0]["text"] == original
            assert len({h["memory_id"] for h in hits}) == len(hits)
            print(f"PASS {mode}: first={hits[0]['memory_id']}, score={hits[0]['score']:.9f}", flush=True)
        call("POST", "/search", {"query": "", "mode": "semantic"}, 400, "Error")
        call("GET", "/memories/tutorial-key", None, 404, "Error", user=owner + "-other")
        updated = call("PUT", "/memories/tutorial-key", {"text": "Запасной ключ от мастерской теперь хранится в синей коробке.", "version": 1}, 200, "Memory")
        assert updated["version"] == 2
        assert call("GET", "/memories/tutorial-key", None, 200, "Memory") == updated
        call("PUT", "/memories/tutorial-key", {"text": original, "version": 1}, 409, "Error")
        evidence["status"] = "PASS"
    except Exception as error:
        evidence["status"] = "FAIL"
        evidence["failure"] = str(error)
        raise
    finally:
        evidence["finished_at"] = datetime.now(timezone.utc).isoformat()
        args.output.write_text(json.dumps(evidence, ensure_ascii=False, indent=2) + "\n")
    print(f"PASS: {len(evidence['calls'])} API calls; evidence: {args.output}")


if __name__ == "__main__":
    main()
