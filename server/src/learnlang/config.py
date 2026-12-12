"""Settings from environment variables, with server/.env loaded first if present."""

from __future__ import annotations

import os
from dataclasses import dataclass
from functools import lru_cache
from pathlib import Path

from dotenv import load_dotenv

SERVER_DIR = Path(__file__).resolve().parents[2]


@dataclass(frozen=True)
class Settings:
    api_token: str
    ollama_url: str
    ollama_model: str
    db_path: Path
    dict_en_path: Path
    default_profile: str


def _path(value: str) -> Path:
    p = Path(value)
    return p if p.is_absolute() else SERVER_DIR / p


@lru_cache
def get_settings() -> Settings:
    load_dotenv(SERVER_DIR / ".env")
    token = os.environ.get("API_TOKEN", "")
    if len(token) < 24 or token == "change-me":
        raise RuntimeError("請在 server/.env 設定 API_TOKEN（至少 24 個字元的隨機字串）")
    return Settings(
        api_token=token,
        ollama_url=os.environ.get("OLLAMA_URL", "http://127.0.0.1:11434"),
        ollama_model=os.environ.get("OLLAMA_MODEL", "qwen2.5:7b"),
        db_path=_path(os.environ.get("DB_PATH", "data/app.sqlite")),
        dict_en_path=_path(os.environ.get("DICT_EN_PATH", "data/dict_en.sqlite")),
        default_profile=os.environ.get("DEFAULT_PROFILE", "en-toeic"),
    )
