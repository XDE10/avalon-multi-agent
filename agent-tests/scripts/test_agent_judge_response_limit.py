#!/usr/bin/env python3
"""Regression assertions for bounded hybrid-judge provider responses."""
from io import BytesIO

from agent_judge import MAX_PROVIDER_RESPONSE_BYTES, _read_provider_response


class FakeResponse(BytesIO):
    def __init__(self, body: bytes, declared_length=None):
        super().__init__(body)
        self.headers = {}
        if declared_length is not None:
            self.headers["Content-Length"] = str(declared_length)


class UnreadableOversizedResponse:
    headers = {"Content-Length": str(MAX_PROVIDER_RESPONSE_BYTES + 1)}

    def read(self, _size: int) -> bytes:
        raise AssertionError("oversized declared responses must not be read")


try:
    _read_provider_response(UnreadableOversizedResponse())
    raise AssertionError("oversized Content-Length was accepted")
except ValueError:
    pass

try:
    _read_provider_response(FakeResponse(b"x" * (MAX_PROVIDER_RESPONSE_BYTES + 1)))
    raise AssertionError("oversized streamed response was accepted")
except ValueError:
    pass

valid = '{"choices":[{"message":{"content":"正常"}}]}'.encode("utf-8")
assert _read_provider_response(FakeResponse(valid, len(valid))) == valid.decode("utf-8")

print("PASS provider responses are capped before JSON parsing while normal UTF-8 remains intact")
