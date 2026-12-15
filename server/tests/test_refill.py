import random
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


def _fresh(item, n):
    out = deepcopy(item)
    out["passage"] = out["passage"] + f" Note {n}."
    return out


class _Profile:
    id = get_settings().default_profile
    scenes = ["office"]


def test_checked_sets_publish_without_review(client, monkeypatch):
    s = get_settings()
    c = db.connect(s.db_path)
    monkeypatch.setattr(refill, "synthesize", lambda item, path: path.write_bytes(b"test"))
    item = next(examples())
    directory = s.db_path.parent / "audio"
    directory.mkdir(exist_ok=True)
    assert refill.publish_checked(c, s.default_profile, item, directory, "fake")
    assert not refill.publish_checked(c, s.default_profile, item, directory, "fake")
    body = client.post("/sync", json={}).json()
    assert len(body["exercises"]) == 1 and body["quality"]["pending"] == 0


def test_night_refill_takes_turns_and_stops_at_the_limits(client, monkeypatch):
    s = get_settings()
    c = db.connect(s.db_path)
    monkeypatch.setattr(refill, "synthesize", lambda item, path: path.write_bytes(b"test"))
    bank = {x["part"]: x for x in examples()}
    made = iter(range(1000))

    def generate(llm, part, scene, rng, expired):
        if part == 6:
            raise ValueError("blind check")  # this part never passes
        return _fresh(bank[part], next(made))

    monkeypatch.setattr(refill, "generate", generate)
    llm = type("L", (), {"model": "fake"})()
    directory = s.db_path.parent / "audio"
    directory.mkdir(exist_ok=True)
    refill.refill(c, _Profile, llm, random.Random(1), lambda: False, directory)
    parts = [x["part"] for x in refill.releases(c, s.default_profile)]
    for part in (2, 3, 4, 7):
        assert parts.count(part) == refill.SETS_PER_NIGHT
    assert 6 not in parts
    six = c.execute("SELECT count(*) FROM settings WHERE key GLOB ?",
                    (f"refill:{s.default_profile}:*:6*",)).fetchone()[0]
    assert six == refill.TRIES_PER_NIGHT
    q = refill.quality(c, s.default_profile)
    assert q["blind"] == refill.TRIES_PER_NIGHT and q["dayReleased"] == 4 * refill.SETS_PER_NIGHT
    # a second run the same night adds nothing
    refill.refill(c, _Profile, llm, random.Random(1), lambda: False, directory)
    assert len(refill.releases(c, s.default_profile)) == 4 * refill.SETS_PER_NIGHT


def test_night_refill_stops_when_time_is_up(client, monkeypatch):
    s = get_settings()
    c = db.connect(s.db_path)
    calls = []
    monkeypatch.setattr(refill, "generate", lambda *a: calls.append(1) or (_ for _ in ()).throw(ValueError("time limit")))
    refill.refill(c, _Profile, type("L", (), {"model": "fake"})(), random.Random(1), lambda: False, s.db_path.parent)
    assert len(calls) == 1
    assert not c.execute("SELECT 1 FROM settings WHERE key GLOB 'refill:*'").fetchone()


def test_old_drafts_are_checked_again(client, monkeypatch):
    s = get_settings()
    c = db.connect(s.db_path)
    profile = s.default_profile
    monkeypatch.setattr(refill, "synthesize", lambda item, path: path.write_bytes(b"test"))
    good, bad = (_fresh(x, n) for n, x in enumerate(list(examples())[:2]))
    with c:
        assert refill.stage(c, profile, good, "fake") and refill.stage(c, profile, bad, "fake")

    def blind(ask, item, q):
        if item["passage"] == bad["passage"]:
            raise ValueError("blind check")

    monkeypatch.setattr(refill, "blind_check", blind)
    directory = s.db_path.parent / "audio"
    directory.mkdir(exist_ok=True)
    assert refill.publish_staged(c, profile, None, None, lambda: False, directory) == (1, 1)
    assert [x["passage"] for x in refill.releases(c, profile)] == [good["passage"]]
    q = refill.quality(c, profile)
    assert q["pending"] == 0 and q["published"] == 1 and q["rejected"] == 1
    # turned down for good: the same passage is not staged again
    assert not refill.stage(c, profile, bad, "fake")
