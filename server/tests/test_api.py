import uuid
from datetime import date, timedelta

from fastapi.testclient import TestClient

TODAY = date.today()


def at(day_offset: int = 0, hour: int = 9) -> str:
    """Client-local timestamp in Taiwan time."""
    return f"{(TODAY + timedelta(days=day_offset)).isoformat()}T{hour:02d}:00:00+08:00"


def question_by_qtype(pack: dict, qtype: str) -> dict:
    return next(q for q in pack["questions"] if q["qtype"] == qtype)


def item(sync_resp: dict, item_id: int) -> dict:
    return next(i for i in sync_resp["review_items"] if i["id"] == item_id)


def test_requires_token(client: TestClient):
    assert client.get("/health", headers={"Authorization": "Bearer wrong"}).status_code == 401
    assert client.get("/health", headers={"Authorization": ""}).status_code == 401


def test_health(client: TestClient):
    body = client.get("/health").json()
    assert body["dictionary"] == "ok"
    assert body["packs_ready"] == 3
    assert body["reviews_due"] == 4


def test_packs_stay_available_until_acked(client: TestClient):
    first = client.get("/packs").json()
    assert [p["slug"] for p in first] == ["gold-en-001", "gold-en-002", "gold-en-003"]
    assert len(first[0]["questions"]) == 3

    # Network dropped before the phone saved them: fetching again returns the same packs.
    assert [p["id"] for p in client.get("/packs").json()] == [p["id"] for p in first]

    resp = client.post("/sync", json={"acked_pack_ids": [first[0]["id"]]}).json()
    assert resp["acked_pack_ids"] == [first[0]["id"]]
    assert [p["slug"] for p in client.get("/packs").json()] == ["gold-en-002", "gold-en-003"]


def test_resent_attempt_counts_once(client: TestClient):
    pack = client.get("/packs").json()[0]
    q = question_by_qtype(pack, "form_cloze")  # targets "comply with"
    attempt = {"client_uuid": str(uuid.uuid4()), "kind": "question", "question_id": q["id"],
               "question_version": q["version"], "chosen": q["answer"], "answered_at": at()}

    r1 = client.post("/sync", json={"attempts": [attempt]}).json()
    r2 = client.post("/sync", json={"attempts": [attempt]}).json()
    assert r1["accepted_attempts"] == [attempt["client_uuid"]]
    assert r2["duplicate_attempts"] == [attempt["client_uuid"]]

    it = item(r2, q["target_item_id"])
    assert (it["reps"], it["interval_days"]) == (1, 1)
    assert it["due_at"] == (TODAY + timedelta(days=1)).isoformat()


def test_wrong_answer_resets_to_tomorrow(client: TestClient):
    pack = client.get("/packs").json()[0]
    q = question_by_qtype(pack, "form_cloze")
    wrong = next(letter for letter in "ABCD" if letter != q["answer"])
    r = client.post("/sync", json={"attempts": [{
        "client_uuid": str(uuid.uuid4()), "kind": "question", "question_id": q["id"],
        "chosen": wrong, "answered_at": at()}]}).json()
    it = item(r, q["target_item_id"])
    assert (it["lapses"], it["streak"], it["interval_days"]) == (1, 0, 1)


def test_reading_mistake_does_not_touch_word_progress(client: TestClient):
    pack = client.get("/packs").json()[1]  # gold-en-002: its comprehension question has no target
    q = question_by_qtype(pack, "comprehension")
    assert q["target_item_id"] is None
    before = client.post("/sync", json={}).json()["review_items"]
    r = client.post("/sync", json={"attempts": [{
        "client_uuid": str(uuid.uuid4()), "kind": "question", "question_id": q["id"],
        "chosen": "A", "answered_at": at()}]}).json()
    assert len(r["accepted_attempts"]) == 1
    assert [(i["id"], i["reps"]) for i in r["review_items"]] == [(i["id"], i["reps"]) for i in before]


def test_offline_week_uploaded_at_once_counts_separate_days(client: TestClient):
    items = client.post("/sync", json={}).json()["review_items"]
    target = items[0]["id"]
    attempts = [{"client_uuid": str(uuid.uuid4()), "kind": "review", "review_item_id": target,
                 "self_grade": "recalled", "answered_at": at(day)} for day in (0, 1, 4)]
    attempts.append({"client_uuid": str(uuid.uuid4()), "kind": "review", "review_item_id": target,
                     "self_grade": "forgot", "answered_at": at(4, hour=21)})  # same day again: logged only
    r = client.post("/sync", json={"attempts": list(reversed(attempts))}).json()  # order must not matter
    assert len(r["accepted_attempts"]) == 4
    it = item(r, target)
    assert (it["reps"], it["streak"], it["interval_days"], it["familiar"]) == (3, 3, 7, True)


def test_rejects_bad_attempts_without_blocking_others(client: TestClient):
    good = {"client_uuid": str(uuid.uuid4()), "kind": "review",
            "review_item_id": client.post("/sync", json={}).json()["review_items"][0]["id"],
            "self_grade": "recalled", "answered_at": at()}
    bad = {"client_uuid": str(uuid.uuid4()), "kind": "question", "question_id": 9999,
           "chosen": "A", "answered_at": at()}
    r = client.post("/sync", json={"attempts": [bad, good]}).json()
    assert r["accepted_attempts"] == [good["client_uuid"]]
    assert r["rejected_attempts"][0]["client_uuid"] == bad["client_uuid"]


def test_attempt_needs_timezone(client: TestClient):
    r = client.post("/sync", json={"attempts": [{
        "client_uuid": str(uuid.uuid4()), "kind": "review", "review_item_id": 1,
        "self_grade": "recalled", "answered_at": "2026-12-12T09:00:00"}]})
    assert r.status_code == 422


def test_lookup_creates_word_from_dictionary(client: TestClient):
    lookups = [
        {"client_uuid": str(uuid.uuid4()), "raw_word": "negotiations",
         "context_sentence": "The negotiations with the vendor took three weeks."},
        {"client_uuid": str(uuid.uuid4()), "raw_word": "xyzzyq"},
    ]
    r = client.post("/sync", json={"lookups": lookups}).json()
    assert [x["status"] for x in r["lookups"]] == ["done", "pending"]

    words = client.get("/words", params={"since": r["server_time"]}).json()["words"]
    assert "negotiation" in [w["lemma"] for w in words]
    # resending the same lookup is a no-op
    again = client.post("/sync", json={"lookups": lookups[:1]}).json()
    assert again["lookups"][0]["word_id"] == r["lookups"][0]["word_id"]


def test_words_include_edges(client: TestClient):
    words = {w["lemma"]: w for w in client.get("/words").json()["words"]}
    assert words["comply"]["edges"][0]["target"] == "comply with"
    assert words["comply"]["senses"][0]["pos"] == "vi."


def test_jobs_only_queue(client: TestClient):
    r = client.post("/jobs/packs", json={"count": 3})
    assert r.status_code == 202
    assert r.json()["status"] == "pending"
