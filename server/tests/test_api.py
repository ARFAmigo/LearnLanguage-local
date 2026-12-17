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


def test_reinstalled_app_can_restore_packs_and_answers(client: TestClient):
    packs = client.get("/packs").json()
    q = packs[0]["questions"][0]
    client.post("/sync", json={
        "acked_pack_ids": [p["id"] for p in packs],
        "attempts": [{"client_uuid": str(uuid.uuid4()), "kind": "question", "question_id": q["id"],
                      "chosen": "B", "answered_at": at()}],
    })
    assert client.get("/packs").json() == []  # normal fetch: nothing new

    restored = client.get("/packs", params={"restore": "true"}).json()
    assert [p["slug"] for p in restored] == ["gold-en-001", "gold-en-002", "gold-en-003"]
    answered = {x["id"]: x["answered"] for p in restored for x in p["questions"]}
    assert answered[q["id"]] == "B"
    assert sum(v is not None for v in answered.values()) == 1


def test_placement_and_level_sync(client):
    r = client.get("/placement")
    if r.status_code == 503:
        import pytest
        pytest.skip("需要 dict_en.sqlite")
    items = r.json()["items"]
    assert len(items) == 20
    assert {i["level"] for i in items} == {"A1", "A2", "B1", "B2", "C1"}
    for i in items:
        assert len(i["options"]) == 4 and len(set(i["options"])) == 4 and 0 <= i["answer"] < 4

    assert client.post("/sync", json={}).json()["level"] is None
    lv = {"level": "B2", "source": "placement", "set_at": "2026-12-13T09:00:00+08:00"}
    assert client.post("/sync", json={"level": lv}).json()["level"]["level"] == "B2"
    older = {"level": "A2", "source": "manual", "set_at": "2026-12-12T09:00:00+08:00"}
    assert client.post("/sync", json={"level": older}).json()["level"]["level"] == "B2"  # newest wins


def test_placement_never_leaks_answers(client):
    r = client.get("/placement")
    if r.status_code == 503:
        return
    items = r.json()["items"]
    answers = {i["options"][i["answer"]] for i in items}
    for i in items:
        wrong = {o for k, o in enumerate(i["options"]) if k != i["answer"]}
        assert not (wrong & answers)


def test_dictionary_and_add_word(client):
    r = client.get("/dict", params={"q": "went"}).json()
    assert r["found"] and r["lemma"] == "go" and r["senses"] and r["word_id"] is None
    assert not client.get("/dict", params={"q": "xyzzyq"}).json()["found"]
    words = [w["word"] for w in client.get("/dict/suggest", params={"q": "sched"}).json()["words"]]
    assert "schedule" in words

    w = client.post("/words", json={"word": "went"}).json()
    assert w["lemma"] == "go" and w["status"] == "learning" and w["forms"]
    assert client.get("/dict", params={"q": "go"}).json()["word_id"] == w["id"]
    assert client.post("/words", json={"word": "xyzzyq"}).status_code == 404


def test_word_status(client):
    words = client.get("/words").json()["words"]
    target = next(w for w in words if w["lemma"] == "postpone")
    known = {"word_id": target["id"], "status": "known", "set_at": "2026-12-13T09:00:00+08:00"}
    client.post("/sync", json={"word_status": [known]})
    assert next(w for w in client.get("/words").json()["words"] if w["id"] == target["id"])["status"] == "known"
    assert client.get("/health").json()["reviews_due"] == 3  # postpone's review no longer counts

    older = {**known, "status": "learning", "set_at": "2026-12-12T09:00:00+08:00"}
    client.post("/sync", json={"word_status": [older]})  # stale change is ignored
    assert next(w for w in client.get("/words").json()["words"] if w["id"] == target["id"])["status"] == "known"

    back = {**known, "status": "learning", "set_at": "2026-12-14T21:00:00+08:00"}
    items = client.post("/sync", json={"word_status": [back]}).json()["review_items"]
    assert [i["due_at"] for i in items if i["word_id"] == target["id"]] == ["2026-12-14"]  # due on the phone's date


def test_stock_stats_and_cap(client):
    st = client.post("/sync", json={}).json()["stock"]
    assert st["cap"] == 1000 and st["total"] == 9 and st["unanswered"] == 9
    assert {t["key"] for t in st["by_type"]} == {"form_cloze", "context_cloze", "comprehension"}
    st = client.post("/sync", json={"stock_cap": {"cap": 2000, "set_at": "2026-12-13T08:00:00+08:00"}}).json()["stock"]
    assert st["cap"] == 2000
    st = client.post("/sync", json={"stock_cap": {"cap": 300, "set_at": "2026-12-12T08:00:00+08:00"}}).json()["stock"]
    assert st["cap"] == 2000  # older change ignored


def test_part5_packs_are_fetched_separately(client):
    from learnlang import db, repo
    from learnlang.config import get_settings
    from learnlang.dictionary import Dictionary
    s = get_settings()
    conn = db.connect(s.db_path)
    item = {"slug": "p5-test", "genre": "part5", "scene": "辦公室", "title": "文法", "passage": "",
            "core_word": None, "review_words": [], "level": "B1",
            "questions": [{"qtype": "form_cloze", "stem": "Please submit the report ____ Friday.",
                           "options": [{"text": t, "error_type": "none" if t == "by" else "grammar",
                                        "reason_zh": "" if t == "by" else "不表示期限"}
                                       for t in ("by", "in", "on", "at")],
                           "answer": "A", "explanation_zh": "by 表示期限，在某時間之前完成。", "target": None}]}
    with conn:
        repo.insert_pack(conn, Dictionary(s.dict_en_path), "en-toeic", "en", item, source="llm", model="fake")
    p5 = client.get("/packs", params={"kind": "part5", "limit": 50}).json()
    reading = client.get("/packs", params={"kind": "reading", "limit": 50}).json()
    assert [p["genre"] for p in p5] == ["part5"] and p5[0]["passage"] == ""
    assert all(p["genre"] != "part5" for p in reading) and len(reading) == 3
    st = client.post("/sync", json={"part5_cap": {"cap": 500, "set_at": "2026-12-13T08:00:00+08:00"}}).json()["stock"]
    assert st["total"] == 9 and st["part5"]["cap"] == 500 and st["part5"]["unanswered"] == 1
    qid = p5[0]["questions"][0]["id"]
    for _ in range(2):
        resp = client.post("/sync", json={"reports": {str(qid): "雙解"}}).json()
        assert qid in resp["blocked"]
        assert resp["stock"]["part5"]["unanswered"] == 0
    assert not client.get("/packs", params={"kind":"part5", "restore": True}).json()


def test_writing_retry_keeps_srs_and_stores_only_evidence(client, tmp_path):
    import sqlite3
    row = dict(uid=str(uuid.uuid4()), lang="en", day=str(TODAY), task="past-0", first="ok",
               result="sort", hint=4, seconds=20, text="private answer")
    before = client.post("/sync", json={}).json()["review_items"]
    for _ in range(2):
        out = client.post("/sync", json={"writing":[row]}).json()
        assert out["writingAck"] == [row["uid"]]
        assert out["review_items"] == before
    with sqlite3.connect(tmp_path/"app.sqlite") as con:
        saved = con.execute("select value_json from settings where key like 'writing:%'").fetchall()
        assert len(saved) == 1 and "private" not in saved[0][0]


def test_part5_notes_give_translation_and_option_meanings(client):
    from learnlang import db, part5, repo
    from learnlang.config import get_settings
    from learnlang.dictionary import Dictionary
    s = get_settings()
    conn = db.connect(s.db_path)
    item = {"slug": "p5-notes", "genre": "part5", "scene": "辦公室", "title": "詞彙", "passage": "",
            "core_word": "equality", "review_words": [], "level": "B1",
            "questions": [{"qtype": "form_cloze", "stem": "We value ____ at work.",
                           "options": [{"text": t, "error_type": "none" if t == "equality" else "nuance",
                                        "reason_zh": "" if t == "equality" else "意思不對"}
                                       for t in ("equality", "benefit", "because of", "xqzv")],
                           "answer": "A", "explanation_zh": "equality 是平等，符合句意。", "target": None}]}
    with conn:
        repo.insert_pack(conn, Dictionary(s.dict_en_path), "en-toeic", "en", item, source="llm", model="fake")
    q = client.get("/packs", params={"kind": "part5"}).json()[0]["questions"][0]
    assert q["stem_zh"] is None                     # not translated yet
    assert q["meanings"][0] and "平等" in q["meanings"][0] and q["meanings"][3] is None
    with conn:
        ((kind, ref, row),) = part5.untranslated(conn, 10)
        assert part5.full_sentence(row) == "We value equality at work."
        part5.save_translation(conn, kind, ref, "我們重視職場平等。")
    assert part5.untranslated(conn, 10) == []
    notes = client.post("/part5/notes", json={"ids": [q["id"], 999999]}).json()
    assert notes == [{"id": q["id"], "stem_zh": "我們重視職場平等。", "meanings": q["meanings"]}]
    reading = client.get("/packs", params={"kind": "reading"}).json()[0]["questions"][0]
    assert reading["stem_zh"] is None and reading["meanings"] == []


def test_batch_start_stop_and_status(client: TestClient, monkeypatch):
    from learnlang import batch, control
    kicked = []
    monkeypatch.setattr(control, "kick", lambda: kicked.append(1) or True)
    monkeypatch.setattr(batch, "free_memory_pct", lambda: 20)
    r = client.post("/batch/start")
    assert r.status_code == 409 and "記憶體" in r.json()["detail"] and not kicked   # Mac is busy
    monkeypatch.setattr(batch, "free_memory_pct", lambda: 60)
    r = client.post("/batch/start").json()
    assert kicked and r["waiting"] and "開始出題" in r["note"]
    s = client.get("/batch/status").json()
    assert s["waiting"] and not s["running"] and s["made"] == 0
    r = client.post("/batch/stop").json()
    assert r["note"] == "目前沒有在出題" and not client.get("/batch/status").json()["waiting"]
    assert client.post("/batch/skip-tonight").json()["skip_tonight"]
    assert client.get("/batch/status").json()["skip_tonight"]
    assert not client.post("/batch/resume-tonight").json()["skip_tonight"]
    assert client.post("/batch/skip-tonight", headers={"Authorization": "Bearer wrong"}).status_code == 401
    assert client.get("/batch/status", headers={"Authorization": "Bearer wrong"}).status_code == 401


def test_reading_zh_dictionary_cache_and_queue(client):
    """#25: short options get 📖 at once, long texts are queued, translated, then served from the cache."""
    from learnlang import db, reading_zh
    from learnlang.config import get_settings
    para = "We are pleased to  announce that the office will move to a larger building next month."
    out = client.post("/zh", json={"texts": [para, "  "], "words": ["however", para]}).json()
    assert [o["text"] for o in out] == [reading_zh.norm(para), "however"]      # blank dropped, duplicates merged
    assert out[1]["src"] == "📖" and out[1]["zh"]                                # dictionary meaning right away
    assert out[0] == {"text": reading_zh.norm(para), "zh": None, "src": "🤖"}    # queued for tonight
    conn = db.connect(get_settings().db_path)
    assert reading_zh.queued(conn, 10) == [(reading_zh.key(para), reading_zh.norm(para))]

    class FakeLlm:
        def ask(self, schema, system, prompt, **kw):
            assert "text into Traditional Chinese" in prompt and schema.__name__ == "PassageZhOut"
            return schema(zh="我們很高興宣布，辦公室下個月將搬到更大的大樓。")
    assert reading_zh.translate_queued(conn, FakeLlm(), 10) == 1
    assert reading_zh.queued(conn, 10) == []
    again = client.post("/zh", json={"texts": [para]}).json()
    assert again[0]["src"] == "🤖" and again[0]["zh"].startswith("我們很高興")   # Taiwan wording may adjust a word
    assert client.post("/zh", json={"texts": [para]}, headers={"Authorization": "Bearer wrong"}).status_code == 401


def test_reading_zh_queue_wakes_the_batch(client):
    from datetime import datetime
    from learnlang import batch, db, reading_zh
    from learnlang.config import get_settings
    conn = db.connect(get_settings().db_path)
    with conn:
        reading_zh.notes(conn, None, ["Please send the signed contract back to us by Friday afternoon."])
    assert reading_zh.queued(conn, 5)
    assert batch.decide(conn, datetime(2026, 12, 15, 3, 0), 60).run      # 03:00, queue waiting → runs


def test_reading_zh_options_get_two_parts_of_speech_and_stray_english_is_rejected(client):
    from learnlang import part5, reading_zh
    out = client.post("/zh", json={"texts": ["Dear colleagues,"], "words": ["while", "To welcome a new member"]}).json()
    by = {o["text"]: o for o in out}
    assert by["Dear colleagues,"]["src"] == "🤖" and by["Dear colleagues,"]["zh"] is None   # a line: translated
    assert by["while"]["src"] == "📖" and "conj." in by["while"]["zh"]                    # not only "n. 一會兒"
    assert by["To welcome a new member"]["src"] == "🤖"                                  # long option: translated

    class Llm:
        def __init__(self, answers): self.answers = list(answers)
        def ask(self, schema, system, prompt, **kw): return schema(zh=self.answers.pop(0))
    asked = []

    class Named(Llm):
        def ask(self, schema, system, prompt, **kw):
            asked.append(system)
            return super().ask(schema, system, prompt, **kw)
    assert part5.translate(Named(["新 desks 是用木頭做的。", "新的辦公桌是木頭做的。"]),
                           "The new desks are made of wood.", passage=True) == "新的辦公桌是木頭做的。"
    assert "as well" not in asked[0] and "as well: desks" in asked[1]   # the retry names the word
    assert part5.translate(Llm(["寄件者：Harbor Fitness Club"]), "From: Harbor Fitness Club", passage=True) \
        == "寄件者：Harbor Fitness Club"


def test_reading_zh_dictionary_stands_in_for_a_stubborn_english_word():
    from learnlang import part5

    class Stubborn:
        def ask(self, schema, system, prompt, **kw):
            return schema(zh="Technician們將在週五晚上斷開所有電腦的連線。")
    t = "Our technicians will disconnect all computers on Friday evening."
    assert part5.translate(Stubborn(), t, passage=True) == ""                       # no dictionary: nothing
    assert part5.translate(Stubborn(), t, passage=True, word_zh={"Technician": "技術員"}.get) \
        == "技術員們將在週五晚上斷開所有電腦的連線。"
    assert part5.translate(Stubborn(), t, passage=True, word_zh=lambda w: None) == ""   # unknown word: nothing


def test_reading_zh_no_dictionary_stand_in_for_a_verb_phrase():
    from learnlang import part5

    class Slip:
        def ask(self, schema, system, prompt, **kw):
            return schema(zh="所有申請必須於5月10日前 Reach us前送達。")
    assert part5.translate(Slip(), "All requests must reach us by May 10.", passage=True,
                           word_zh={"Reach": "伸出", "us": "我們"}.get) == ""


def test_reading_zh_dollars_are_not_taiwan_dollars():
    from learnlang import part5

    class Llm:
        def __init__(self): self.answers = ["標準午餐：每人新臺幣12元", "標準午餐：每人12美元"]
        def ask(self, schema, system, prompt, **kw): return schema(zh=self.answers.pop(0))
    assert part5.translate(Llm(), "Standard lunch: $12 per person", passage=True) == "標準午餐：每人12美元"
