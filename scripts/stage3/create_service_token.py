#!/usr/bin/env python3
"""Create a 5-minute service JWT for the trusted local demo; secret stays in the environment."""
import base64
import hashlib
import hmac
import json
import os
import time


def token(secret):
    if len(secret.encode()) < 32:
        raise ValueError("SERVICE_JWT_SECRET must be at least 32 bytes")
    def encode(value):
        return base64.urlsafe_b64encode(json.dumps(value, separators=(",", ":")).encode()).rstrip(b"=")
    now = int(time.time())
    message = encode({"alg": "HS256", "typ": "JWT"}) + b"." + encode({"iss": "jarvis-internal", "aud": ["jarvis-services"],
        "sub": "stage3-demo", "svc": "stage3-demo", "roles": ["SVC_INTERNAL"], "token_type": "service", "iat": now, "exp": now + 300})
    signature = base64.urlsafe_b64encode(hmac.new(secret.encode(), message, hashlib.sha256).digest()).rstrip(b"=")
    return (message + b"." + signature).decode()


if __name__ == "__main__":
    print(token(os.environ["SERVICE_JWT_SECRET"]))
