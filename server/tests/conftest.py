import json
from pathlib import Path

import pytest
from fastapi.testclient import TestClient

SERVER_DIR = Path(__file__).resolve().parents[1]
DICT_PATH = SERVER_DIR / "data" / "dict_en.sqlite"
SEED = SERVER_DIR / "seed" / "gold_packs_en.json"
TOKEN = "test-token-0123456789abcdef"


@pytest.fixture
def client(tmp_path, monkeypatch):
    if not DICT_PATH.exists():
        pytest.skip("需要先執行 scripts/import_ecdict.py 產生 dict_en.sqlite")
    monkeypatch.setenv("API_TOKEN", TOKEN)
    monkeypatch.setenv("DB_PATH", str(tmp_path / "app.sqlite"))
    monkeypatch.setenv("DICT_EN_PATH", str(DICT_PATH))

    from learnlang import db, repo
    from learnlang.config import get_settings
    from learnlang.dictionary import Dictionary

    get_settings.cache_clear()
    data = json.loads(SEED.read_text(encoding="utf-8"))
    conn = db.connect(tmp_path / "app.sqlite")
    with conn:
        for pack in data["packs"]:
            repo.insert_pack(conn, Dictionary(DICT_PATH), data["profile"], "en", pack)
    conn.close()

    from learnlang.api import app

    with TestClient(app, headers={"Authorization": f"Bearer {TOKEN}"}) as c:
        yield c
    get_settings.cache_clear()
