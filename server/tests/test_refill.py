from copy import deepcopy

import pytest

from learnlang import db, refill
from learnlang.config import get_settings
from scripts.stage_extension import examples
from scripts.review_candidates import resolve


def test_examples():
    bank = list(examples())
    assert {s["part"] for s in bank} == set(refill.PARTS)
    for s in bank:
        refill.validate(s)
        broken = deepcopy(s)
        opts = broken["questions"][0]["choices"]
        opts[0] = opts[1]
        with pytest.raises(ValueError):
            refill.validate(broken)
        opts[0] = "中文"
        with pytest.raises(ValueError):
            refill.validate(broken)


def test_gate_and_audio(client, monkeypatch):
    s = get_settings()
    c = db.connect(s.db_path)
    item = next(examples())
    profile = s.default_profile
    with c:
        assert refill.stage(c,profile,item,"fake")
        assert not refill.stage(c,profile,item,"fake")
    key,raw = c.execute("select key,value_json from settings where key like 'candidate:%'").fetchone()
    assert not client.post("/sync", json={}).json()["exercises"]
    assert client.get("/audio/100").status_code == 404
    def fail(item,path):
        raise ValueError("silent")
    monkeypatch.setattr(refill,"synthesize",fail)
    directory = s.db_path.parent/"audio"
    with pytest.raises(ValueError):
        resolve(c,None,profile,key,raw,True,directory)
    assert refill.quality(c,profile)["pending"] == 1
    directory.mkdir()
    monkeypatch.setattr(refill,"synthesize",lambda item,path: path.write_bytes(b"test"))
    resolve(c,None,profile,key,raw,True,directory)
    assert not refill.stage(c,profile,item,"fake")
    body = client.post("/sync", json={}).json()
    assert len(body["exercises"]) == 1
    assert body["quality"]["published"] == 1
    assert client.get("/audio/100").content == b"test"
    assert client.get("/audio/100",headers={"Authorization":"Bearer wrong"}).status_code == 401


def test_questions_cannot_repeat_or_leak_numbers():
    item = next(s for s in examples() if s["part"] == 4)
    first, second, third = item["questions"]
    first["choices"][1] = "20%"
    second["choices"][3] = "20%"
    with pytest.raises(ValueError, match="repeated answer"):
        refill.validate(item)
    second["choices"][3] = "A reduction of 20%."
    with pytest.raises(ValueError, match="numeric clue"):
        refill.validate(item)
