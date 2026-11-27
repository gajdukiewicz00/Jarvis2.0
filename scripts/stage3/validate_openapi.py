#!/usr/bin/env python3
"""Validate the OpenAPI document, all its examples and the controller route inventory."""
import json
from pathlib import Path
import re
from jsonschema import Draft4Validator
from openapi_spec_validator import validate_spec

ROOT = Path(__file__).resolve().parents[2]
SPEC = ROOT / "submission/stage3/openapi.json"


def resolve(schema, spec):
    if isinstance(schema, list):
        return [resolve(value, spec) for value in schema]
    if not isinstance(schema, dict):
        return schema
    if "$ref" in schema:
        value = spec
        for part in schema["$ref"].removeprefix("#/").split("/"):
            value = value[part]
        return resolve(value, spec)
    result = {key: resolve(value, spec) for key, value in schema.items() if key != "nullable"}
    if schema.get("nullable"):
        result["type"] = [result["type"], "null"]
    return result


def main():
    spec = json.loads(SPEC.read_text())
    validate_spec(spec)
    count = 0

    def walk(value):
        nonlocal count
        if isinstance(value, dict):
            if "schema" in value:
                examples = ([value["example"]] if "example" in value else [])
                examples += [e["value"] for e in value.get("examples", {}).values()]
                for example in examples:
                    Draft4Validator(resolve(value["schema"], spec)).validate(example)
                    count += 1
            for nested in value.values():
                walk(nested)
        elif isinstance(value, list):
            for nested in value:
                walk(nested)
    walk(spec)
    controller = (ROOT / "apps/memory-service/src/main/java/org/jarvis/memory/hcr/HcrController.java").read_text()
    base = re.search(r'@RequestMapping\("([^"]+)"\)', controller).group(1)
    implemented = {(base + path, method.lower()) for method, path in re.findall(r'@(Get|Post|Put|Delete)Mapping\("([^"]+)"\)', controller)}
    documented = {(path, method) for path, item in spec["paths"].items() for method in item if method in {"get", "post", "put", "delete"}}
    assert implemented == documented, (implemented, documented)
    print(f"PASS: OpenAPI 3.0.3; {len(documented)} operations; {count} validated examples; controller routes match")


if __name__ == "__main__":
    main()
