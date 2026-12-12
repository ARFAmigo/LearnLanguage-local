"""Minimal Ollama client: /api/chat with Structured Outputs (format = JSON schema) + Pydantic validation."""

from __future__ import annotations

import json
import logging
from typing import TypeVar

import httpx
from pydantic import BaseModel, ValidationError

log = logging.getLogger(__name__)
T = TypeVar("T", bound=BaseModel)


class OllamaError(Exception):
    pass


class Ollama:
    def __init__(self, url: str, model: str, num_ctx: int = 8192, keep_alive: str = "10m", timeout: float = 180,
                 num_predict: int = 1500):
        self.url = url.rstrip("/")
        self.model = model
        self.num_ctx = num_ctx
        self.keep_alive = keep_alive
        self.timeout = timeout
        self.num_predict = num_predict  # stops a runaway structured output (7B sometimes loops)

    def chat_json(self, system: str, user: str, schema: dict, temperature: float, seed: int | None = None) -> dict:
        options = {"temperature": temperature, "num_ctx": self.num_ctx, "num_predict": self.num_predict}
        if seed is not None:
            options["seed"] = seed
        payload = {
            "model": self.model,
            "messages": [{"role": "system", "content": system}, {"role": "user", "content": user}],
            "format": schema,
            "stream": False,
            "keep_alive": self.keep_alive,
            "options": options,
        }
        try:
            r = httpx.post(f"{self.url}/api/chat", json=payload, timeout=self.timeout)
            r.raise_for_status()
            body = r.json()
            if body.get("done_reason") == "length":
                raise OllamaError("output hit num_predict (runaway generation)")
            return json.loads(body["message"]["content"])
        except (httpx.HTTPError, KeyError, json.JSONDecodeError) as e:
            raise OllamaError(str(e)) from e

    def ask(self, out: type[T], system: str, user: str, temperature: float, seed: int | None = None,
            retries: int = 1) -> T:
        """Call the model with `out`'s JSON schema; parse + validate, retrying once on failure."""
        schema = out.model_json_schema()
        last: Exception | None = None
        for attempt in range(retries + 1):
            try:
                data = self.chat_json(system, user, schema, temperature, None if seed is None else seed + attempt)
                return out.model_validate(data)
            except (OllamaError, ValidationError) as e:
                last = e
                log.warning("model output rejected (%s, attempt %d): %s", out.__name__, attempt + 1, str(e)[:200])
        raise OllamaError(f"{out.__name__}: {last}")

    def unload(self) -> None:
        """Free the model's memory right away (keep_alive 0)."""
        try:
            httpx.post(f"{self.url}/api/generate", json={"model": self.model, "keep_alive": 0}, timeout=30)
        except httpx.HTTPError:
            pass

    def available(self) -> bool:
        try:
            tags = httpx.get(f"{self.url}/api/tags", timeout=3).json()
            return any(m.get("name") == self.model or m.get("model") == self.model for m in tags.get("models", []))
        except (httpx.HTTPError, ValueError):
            return False
