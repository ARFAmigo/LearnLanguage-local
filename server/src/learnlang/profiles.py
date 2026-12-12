"""Language/exam profiles (server/profiles/<id>.toml)."""

from __future__ import annotations

import tomllib
from dataclasses import dataclass
from pathlib import Path

PROFILES_DIR = Path(__file__).resolve().parents[2] / "profiles"


@dataclass(frozen=True)
class QType:
    label: str
    errors: tuple[str, ...]


@dataclass(frozen=True)
class Scene:
    zh: str
    en: str  # description given to the model


@dataclass(frozen=True)
class Profile:
    id: str
    lang: str
    explain_lang: str
    model: str
    passage_unit: str
    passage_min: int
    passage_max: int
    genres: tuple[str, ...]
    scenes: tuple[Scene, ...]
    qtypes: dict[str, QType]


def load_profile(profile_id: str) -> Profile:
    data = tomllib.loads((PROFILES_DIR / f"{profile_id}.toml").read_text(encoding="utf-8"))
    p = data["passage"]
    return Profile(
        id=data["id"],
        lang=data["lang"],
        explain_lang=data["explain_lang"],
        model=data["model"],
        passage_unit=p["unit"],
        passage_min=p["min"],
        passage_max=p["max"],
        genres=tuple(p["genres"]),
        scenes=tuple(Scene(s["zh"], s["en"]) for s in data.get("scenes", [])),
        qtypes={k: QType(v["label"], tuple(v["errors"])) for k, v in data["qtypes"].items()},
    )
