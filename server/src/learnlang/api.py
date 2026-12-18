"""FastAPI app. Run (bound to localhost only; Tailscale serve exposes it to the phone):

    uv run uvicorn learnlang.api:app --host 127.0.0.1 --port 8000
"""

from __future__ import annotations

import json
import secrets
import sqlite3
from pathlib import Path
from collections.abc import Iterator
from contextlib import asynccontextmanager
from datetime import date, datetime, timezone
from typing import Annotated, Literal

import httpx
from fastapi import Depends, FastAPI, HTTPException, Query, status
from fastapi.responses import FileResponse
from fastapi.security import HTTPAuthorizationCredentials, HTTPBearer
from pydantic import AwareDatetime, BaseModel, Field

from learnlang import db, repo, srs, refill
from learnlang import batch as batch_mod
from learnlang import control
from learnlang import placement as placement_mod
from learnlang import stock as stock_mod
from learnlang import part5 as part5_mod
from learnlang import part5_topics
from learnlang import reading_zh
from learnlang.config import Settings, get_settings
from learnlang.dictionary import Dictionary

# ── dependencies ────────────────────────────────────────────────────────────

_bearer = HTTPBearer(auto_error=False)


def require_token(
    creds: Annotated[HTTPAuthorizationCredentials | None, Depends(_bearer)],
    settings: Annotated[Settings, Depends(get_settings)],
) -> None:
    if creds is None or not secrets.compare_digest(creds.credentials, settings.api_token):
        raise HTTPException(status.HTTP_401_UNAUTHORIZED, "invalid token", headers={"WWW-Authenticate": "Bearer"})


def get_conn(settings: Annotated[Settings, Depends(get_settings)]) -> Iterator[sqlite3.Connection]:
    conn = db.connect(settings.db_path)
    try:
        yield conn
    finally:
        conn.close()


def get_dict(settings: Annotated[Settings, Depends(get_settings)]) -> Iterator[Dictionary | None]:
    try:
        d = Dictionary(settings.dict_en_path)
    except FileNotFoundError:
        yield None
        return
    try:
        yield d
    finally:
        d.conn.close()


Conn = Annotated[sqlite3.Connection, Depends(get_conn)]
Dict = Annotated[Dictionary | None, Depends(get_dict)]


@asynccontextmanager
async def lifespan(_: FastAPI):
    get_settings()  # fail fast when API_TOKEN is missing
    yield


app = FastAPI(title="LearnLanguage-local", version="0.1.0", lifespan=lifespan,
              dependencies=[Depends(require_token)])

# ── models ──────────────────────────────────────────────────────────────────


class Option(BaseModel):
    text: str
    error_type: str
    reason_zh: str


class QuestionOut(BaseModel):
    id: int
    version: int
    qtype: str
    stem: str
    options: list[Option]
    answer: str
    explanation_zh: str
    evidence: str | None
    target_item_id: int | None
    answered: str | None = None  # the choice the phone already uploaded, so a reinstalled app can restore it
    stem_zh: str | None = None   # 🤖 Part 5 whole-sentence translation ('' = could not translate)
    meanings: list[str | None] = []  # 📖 dictionary meaning of each option (Part 5)


class NotesIn(BaseModel):
    ids: Annotated[list[int], Field(max_length=500)]


class NoteOut(BaseModel):
    id: int
    stem_zh: str | None
    meanings: list[str | None]


class ZhIn(BaseModel):
    texts: Annotated[list[Annotated[str, Field(max_length=3000)]], Field(max_length=500)] = []   # lines, questions
    words: Annotated[list[Annotated[str, Field(max_length=300)]], Field(max_length=500)] = []    # answer options


class ZhOut(BaseModel):
    text: str
    zh: str | None   # None = queued for tonight's batch, '' = could not translate
    src: str         # 📖 dictionary meaning, 🤖 model translation


def _meanings(d: Dictionary | None, options: list[dict]) -> list[str | None]:
    return [part5_mod.gloss(d, o["text"]) for o in options] if d else []


class PackOut(BaseModel):
    id: int
    slug: str
    profile: str
    genre: str
    scene: str | None
    title: str | None
    passage: str
    questions: list[QuestionOut]


class ReviewItemOut(BaseModel):
    id: int
    word_id: int
    lemma: str
    kind: str
    sense_idx: int | None
    edge_id: int | None
    cloze: str
    answer: str
    context_sentence: str | None
    due_at: str
    interval_days: int
    reps: int
    lapses: int
    streak: int
    familiar: bool
    updated_at: str


class AttemptIn(BaseModel):
    client_uuid: str = Field(min_length=8, max_length=64)
    kind: Literal["question", "review"]
    question_id: int | None = None
    question_version: int | None = None
    review_item_id: int | None = None
    chosen: Literal["A", "B", "C", "D"] | None = None
    self_grade: Literal["recalled", "forgot"] | None = None
    answered_at: AwareDatetime


class LookupIn(BaseModel):
    client_uuid: str = Field(min_length=8, max_length=64)
    lang: str = "en"
    raw_word: str = Field(min_length=1, max_length=64)
    context_sentence: str | None = Field(default=None, max_length=1000)
    pack_id: int | None = None


class LevelIO(BaseModel):
    level: Literal["A1", "A2", "B1", "B2", "C1", "C2"]
    source: Literal["placement", "manual"]
    set_at: str  # ISO time with offset; the newest change wins


class WordStatusIn(BaseModel):
    word_id: int
    status: Literal["learning", "known"]
    set_at: str  # ISO time with the phone's offset (its local date decides when reviews come back)


class StockCapIn(BaseModel):
    cap: Annotated[int, Field(ge=0, le=100000)]  # 0 = no cap
    set_at: str


class WritingIn(BaseModel):
    uid: str = Field(pattern=r"^[0-9a-f-]{36}$")
    lang: Literal["en"]
    day: date
    task: str = Field(pattern=r"^[a-z0-9-]{1,48}$")
    first: Literal["ok", "check", "show", "error"]
    result: Literal["solo", "hint", "sort", "check", "fixed", "alt", "review"]
    hint: int = Field(ge=0, le=5)
    seconds: int = Field(ge=0)


class SyncIn(BaseModel):
    writing: list[WritingIn] = Field(default_factory=list, max_length=100)
    reports: dict[int, str] = {}
    level: LevelIO | None = None
    stock_cap: StockCapIn | None = None
    part5_cap: StockCapIn | None = None
    word_status: list[WordStatusIn] = []
    attempts: list[AttemptIn] = []
    lookups: list[LookupIn] = []
    acked_pack_ids: list[int] = []
    since: str | None = None  # server_time from the previous sync (inclusive; client upserts by id)


class Rejected(BaseModel):
    client_uuid: str
    reason: str


class LookupResultOut(BaseModel):
    client_uuid: str
    status: str
    word_id: int | None


class BatchRun(BaseModel):
    started_at: str
    finished_at: str | None
    produced: int
    rejected: int
    relations: int = 0  # new word-web relations from the same run


class BatchStatus(BaseModel):
    pending_jobs: int
    last_run: BatchRun | None


class SyncOut(BaseModel):
    writingAck: list[str] = []
    exercises: list[dict] = []
    quality: dict[str, int] = {}
    blocked: list[int] = []
    blocked_reviews: list[int] = []
    server_time: str
    accepted_attempts: list[str]
    duplicate_attempts: list[str]
    rejected_attempts: list[Rejected]
    lookups: list[LookupResultOut]
    acked_pack_ids: list[int]
    review_items: list[ReviewItemOut]
    batch: BatchStatus
    level: LevelIO | None
    stock: dict  # question stock statistics + cap (see learnlang.stock.stats)


class EdgeOut(BaseModel):
    id: int
    type: str
    target: str
    target_pos: str
    note_zh: str | None
    example: str | None
    source: str


class WordOut(BaseModel):
    id: int
    lang: str
    lemma: str
    pos: str | None
    phonetic: str | None
    senses: list[dict]
    def_source: str
    enriched: bool
    updated_at: str
    edges: list[EdgeOut]
    status: str = "learning"   # learning | known (set by the user)
    level: str | None = None   # estimated CEFR level of the word
    forms: dict[str, str] = {}  # 過去式 → decided ...


class AddWordIn(BaseModel):
    word: str = Field(min_length=1, max_length=64)
    lang: Literal["en"] = "en"


class DictOut(BaseModel):
    query: str
    found: bool
    lemma: str | None = None
    phonetic: str | None = None
    senses: list[dict] = []
    forms: dict[str, str] = {}
    level: str | None = None
    word_id: int | None = None      # already in the user's word cards
    as_written: str | None = None   # the inflected form's own meaning, e.g. "decided" a. 確定的


class WordsOut(BaseModel):
    server_time: str
    words: list[WordOut]


class JobIn(BaseModel):
    profile: str | None = None
    count: int = Field(default=5, ge=1, le=20)


# ── endpoints ───────────────────────────────────────────────────────────────


@app.get("/health")
def health(conn: Conn, d: Dict, settings: Annotated[Settings, Depends(get_settings)]) -> dict:
    try:
        httpx.get(f"{settings.ollama_url}/api/tags", timeout=1.0).raise_for_status()
        ollama = "up"
    except httpx.HTTPError:
        ollama = "down"  # normal during the day: Ollama only matters for the nightly batch
    return {
        "ok": True,
        "db": "ok",
        "dictionary": "ok" if d else "missing",
        "ollama": ollama,
        "packs_ready": conn.execute("SELECT COUNT(*) FROM packs WHERE status IN ('ready','delivered')").fetchone()[0],
        "reviews_due": conn.execute("SELECT COUNT(*) FROM review_items r JOIN words w ON w.id = r.word_id "
                                    "WHERE r.due_at <= ? AND w.status = 'learning'",
                                    (date.today().isoformat(),)).fetchone()[0],
    }


@app.get("/packs")
def get_packs(conn: Conn, d: Dict, settings: Annotated[Settings, Depends(get_settings)],
              profile: str | None = None, limit: Annotated[int, Query(ge=1, le=100)] = 10,
              restore: bool = False, kind: Literal["all", "reading", "part5"] = "all") -> list[PackOut]:
    """Packs not yet acknowledged by the phone. Fetching again returns the same packs until /sync acks them.

    kind picks reading packs (passage + questions) or standalone Part 5 questions; the phone keeps a separate
    number of each. restore=true is for a phone that lost its local data (reinstall, cleared storage): it also returns packs
    the phone had already acknowledged, each question carrying the answer that was uploaded for it.
    """
    statuses = ("ready", "delivered", "acked") if restore else ("ready", "delivered")
    genre = {"all": "", "reading": "AND genre != 'part5'", "part5": "AND genre = 'part5'"}[kind]
    rows = conn.execute(
        f"""SELECT * FROM packs WHERE profile = ? AND status IN ({",".join("?" * len(statuses))}) {genre}
            ORDER BY created_at, id LIMIT ?""",
        (profile or settings.default_profile, *statuses, -1 if kind == "part5" and not restore else limit),
    ).fetchall()
    if kind == "part5" and not restore:   # a mix of topics, not a long run of one (#31); already delivered ones first
        rows = part5_topics.mixed(rows, part5_topics.weights(conn, profile or settings.default_profile))
        rows = sorted(rows, key=lambda r: r["status"] != "delivered")[:limit]
    packs = []
    with conn:
        for p in rows:
            qs = conn.execute(
                "SELECT * FROM questions WHERE pack_id = ? AND status = 'active' ORDER BY id", (p["id"],)
            ).fetchall()
            packs.append(PackOut(
                id=p["id"], slug=p["slug"], profile=p["profile"], genre=p["genre"], scene=p["scene"],
                title=p["title"], passage=p["passage"],
                questions=[QuestionOut(
                    id=q["id"], version=q["version"], qtype=q["qtype"], stem=q["stem"],
                    options=json.loads(q["options_json"]), answer=q["answer"],
                    explanation_zh=q["explanation_zh"], evidence=q["evidence"], target_item_id=q["target_item_id"],
                    answered=_first_answer(conn, q["id"]),
                    **({"stem_zh": q["stem_zh"], "meanings": _meanings(d, json.loads(q["options_json"]))}
                       if p["genre"] == part5_mod.GENRE else {}),
                ) for q in qs],
            ))
            if p["status"] == "ready":
                conn.execute("UPDATE packs SET status = 'delivered', delivered_at = ? WHERE id = ?",
                             (db.now_iso(), p["id"]))
    return packs


@app.post("/part5/notes")
def part5_notes(body: NotesIn, conn: Conn, d: Dict) -> list[NoteOut]:
    """Chinese for Part 5 questions the phone already has: translations made after they were downloaded
    (stem_zh is null until the nightly batch gets to them) and dictionary meanings of the options."""
    if not body.ids:
        return []
    rows = conn.execute(
        f"""SELECT q.id, q.stem_zh, q.options_json FROM questions q JOIN packs p ON p.id = q.pack_id
            WHERE p.genre = ? AND q.id IN ({",".join("?" * len(body.ids))})""", (part5_mod.GENRE, *body.ids))
    return [NoteOut(id=r["id"], stem_zh=r["stem_zh"], meanings=_meanings(d, json.loads(r["options_json"])))
            for r in rows]


@app.post("/zh")
def reading_notes(body: ZhIn, conn: Conn, d: Dict) -> list[ZhOut]:
    """Chinese for Part 6/7 answer pages (#25): 📖 for short options at once, 🤖 translations from the cache;
    texts without one are queued for the nightly batch and come back on a later sync."""
    with conn:
        return [ZhOut(**n) for n in reading_zh.notes(conn, d, body.texts, body.words)]


@app.post("/sync")
def sync(body: SyncIn, conn: Conn, d: Dict, settings: Annotated[Settings, Depends(get_settings)]) -> SyncOut:
    """Upload offline answers, lookups and pack acks. Safe to resend: client_uuid makes every item idempotent."""
    server_time = db.now_iso()
    accepted, duplicate, rejected = [], [], []
    lookup_results = []
    acked = []

    with conn:  # one transaction: an attempt and its schedule update land together or not at all
        # Evidence only. Do not change TOEIC scores or advance a word's SRS.
        for row in body.writing:
            conn.execute("INSERT OR IGNORE INTO settings(key,value_json,updated_at) VALUES (?,?,?)",
                         (f"writing:{row.lang}:{row.uid}", row.model_dump_json(), server_time))
        for qid, reason in body.reports.items():
            row = conn.execute("""SELECT p.id FROM packs p JOIN questions q ON q.pack_id=p.id
                                  WHERE q.id=? AND p.genre='part5'""", (qid,)).fetchone()
            if row:
                conn.execute("UPDATE questions SET status='flagged' WHERE id=?", (qid,))
                conn.execute("UPDATE packs SET status='rejected' WHERE id=?", (row[0],))
                conn.execute("INSERT OR IGNORE INTO settings(key,value_json,updated_at) VALUES (?,?,?)",
                             (f"report:{qid}", json.dumps(reason[:200]), server_time))
        for a in sorted(body.attempts, key=lambda a: a.answered_at):
            reason, correct, item_id = _grade(conn, a)
            if reason:
                rejected.append(Rejected(client_uuid=a.client_uuid, reason=reason))
                continue
            cur = conn.execute(
                """INSERT OR IGNORE INTO attempts (client_uuid, kind, question_id, question_version, review_item_id,
                                                   chosen, self_grade, is_correct, answered_at, received_at)
                   VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
                (a.client_uuid, a.kind, a.question_id, a.question_version, a.review_item_id, a.chosen,
                 a.self_grade, int(correct), a.answered_at.isoformat(), server_time),
            )
            if cur.rowcount == 0:
                duplicate.append(a.client_uuid)
                continue
            accepted.append(a.client_uuid)
            if item_id is not None:
                srs.apply_answer(conn, item_id, correct, a.answered_at.isoformat())

        for ws in body.word_status:
            local = datetime.fromisoformat(ws.set_at)
            repo.set_word_status(conn, ws.word_id, ws.status, _utc(ws.set_at), local.date().isoformat(), server_time)

        if body.stock_cap:
            stock_mod.set_cap(conn, settings.default_profile, body.stock_cap.cap, _utc(body.stock_cap.set_at))
        if body.part5_cap:
            stock_mod.set_cap(conn, settings.default_profile, body.part5_cap.cap, _utc(body.part5_cap.set_at),
                              part5=True)

        if body.level:
            repo.set_level(conn, settings.default_profile, body.level.level, body.level.source,
                           _utc(body.level.set_at))

        for lk in body.lookups:
            lookup_results.append(_record_lookup(conn, d, lk, server_time))

        for pack_id in body.acked_pack_ids:
            cur = conn.execute(
                "UPDATE packs SET status = 'acked', acked_at = ? WHERE id = ? AND status IN ('ready', 'delivered')",
                (server_time, pack_id),
            )
            if cur.rowcount or conn.execute("SELECT 1 FROM packs WHERE id = ? AND status = 'acked'",
                                            (pack_id,)).fetchone():
                acked.append(pack_id)

    return SyncOut(
        writingAck=[row.uid for row in body.writing],
        exercises=refill.releases(conn, settings.default_profile),
        quality=refill.quality(conn, settings.default_profile),
        blocked_reviews=[r[0] for r in conn.execute("""SELECT DISTINCT r.id FROM review_items r
            JOIN questions q ON q.target_item_id=r.id WHERE q.status!='active' AND q.stem=r.cloze""")],
        blocked=[r[0] for r in conn.execute("""SELECT q.id FROM questions q JOIN packs p ON p.id=q.pack_id
                                             WHERE p.genre='part5' AND q.status!='active'""")],
        server_time=server_time,
        accepted_attempts=accepted,
        duplicate_attempts=duplicate,
        rejected_attempts=rejected,
        lookups=lookup_results,
        acked_pack_ids=acked,
        review_items=_review_items(conn, body.since),
        batch=_batch_status(conn),
        level=_level(conn, settings.default_profile),
        stock=stock_mod.stats(conn, settings.default_profile),
    )


class PlacementItem(BaseModel):
    level: str
    word: str
    phonetic: str | None
    options: list[str]
    answer: int


@app.get("/placement")
def placement(conn: Conn, settings: Annotated[Settings, Depends(get_settings)]) -> dict:
    """A fresh vocabulary placement test (20 items, A1–C1), built from the dictionary only."""
    if not settings.dict_en_path.exists():
        raise HTTPException(status.HTTP_503_SERVICE_UNAVAILABLE, "字典尚未匯入")
    dconn = sqlite3.connect(f"file:{settings.dict_en_path}?mode=ro", uri=True)
    try:
        items = placement_mod.build_test(dconn)
    finally:
        dconn.close()
    return {"items": [PlacementItem(**i) for i in items], "per_level": placement_mod.PER_LEVEL,
            "pass_min": placement_mod.PASS_MIN}


@app.get("/words")
def get_words(conn: Conn, d: Dict, lang: str = "en", since: str | None = None) -> WordsOut:
    server_time = db.now_iso()
    rows = conn.execute(
        "SELECT * FROM words WHERE lang = ? AND updated_at >= ? ORDER BY id", (lang, since or "")
    ).fetchall()
    return WordsOut(server_time=server_time, words=[_word_out(conn, d, w) for w in rows])


@app.post("/words")
def add_word(body: AddWordIn, conn: Conn, d: Dict) -> WordOut:
    """Add a dictionary word to the user's word cards (from the dictionary search)."""
    if d is None:
        raise HTTPException(status.HTTP_503_SERVICE_UNAVAILABLE, "字典尚未匯入")
    with conn:
        word_id = repo.ensure_word(conn, d, body.lang, body.word)
    if word_id is None:
        raise HTTPException(status.HTTP_404_NOT_FOUND, "字典裡沒有這個字")
    return _word_out(conn, d, conn.execute("SELECT * FROM words WHERE id = ?", (word_id,)).fetchone())


@app.get("/dict")
def dict_lookup(conn: Conn, d: Dict, q: str = Query(min_length=1, max_length=64)) -> DictOut:
    """Look up any word in ECDICT (works for inflected forms: went → go)."""
    if d is None:
        raise HTTPException(status.HTTP_503_SERVICE_UNAVAILABLE, "字典尚未匯入")
    r = d.lookup(q)
    if r.lemma is None:
        return DictOut(query=q, found=False)
    e = r.lemma
    row = conn.execute("SELECT id FROM words WHERE lang = 'en' AND lemma = ?", (e.word,)).fetchone()
    return DictOut(
        query=q, found=True, lemma=e.word, phonetic=e.phonetic,
        senses=[{"pos": s.pos, "meanings": s.meanings} for s in e.senses],
        forms=e.forms, level=_word_level(d, e.word), word_id=row["id"] if row else None,
        as_written=_as_written(r),
    )


@app.get("/dict/suggest")
def dict_suggest(d: Dict, q: str = Query(min_length=1, max_length=64), limit: int = Query(8, le=20)) -> dict:
    """Words starting with q, most common first (for the search box)."""
    if d is None:
        return {"words": []}
    prefix = q.strip().lower()
    rows = d.conn.execute(
        """SELECT word, def_zh FROM entries WHERE word_lc >= ? AND word_lc < ? AND lemma IS NULL
             AND def_zh IS NOT NULL AND word NOT GLOB '*[^A-Za-z -]*'
           ORDER BY (frq IS NULL OR frq = 0), frq LIMIT ?""", (prefix, prefix + "\uffff", limit)).fetchall()
    out = []
    for row in rows:
        first = (row["def_zh"] or "").splitlines()[0] if row["def_zh"] else ""
        out.append({"word": row["word"], "brief": first[:30]})
    return {"words": out}


@app.post("/jobs/packs", status_code=status.HTTP_202_ACCEPTED)
def request_packs(body: JobIn, conn: Conn, settings: Annotated[Settings, Depends(get_settings)]) -> dict:
    """Only queues a request for the nightly batch. Never starts Ollama during the day."""
    payload = {"profile": body.profile or settings.default_profile, "count": body.count}
    with conn:
        existing = conn.execute("SELECT id FROM job_requests WHERE status = 'pending' AND kind = 'generate_packs'").fetchone()
        if existing:
            return {"job_id": existing["id"], "status": "pending", "note": "已經排程，將在今晚處理"}
        job_id = conn.execute(
            "INSERT INTO job_requests (kind, payload_json, requested_at) VALUES ('generate_packs', ?, ?)",
            (json.dumps(payload), db.now_iso()),
        ).lastrowid
    return {"job_id": job_id, "status": "pending", "note": "將在夜間批次處理"}


# ── start / stop generation by hand (#18) ──────────────────────────────────


def _lock(settings: Settings) -> Path:
    return Path(settings.db_path).parent / "batch.lock"


@app.get("/batch/status")
def batch_status(conn: Conn, settings: Annotated[Settings, Depends(get_settings)]) -> dict:
    return control.status(conn, _lock(settings))


@app.post("/batch/start")
def batch_start(conn: Conn, settings: Annotated[Settings, Depends(get_settings)]) -> dict:
    """Starts generating now (the Mac's own clock decides how long: 4 hours at most, never past 06:30)."""
    if control.is_running(_lock(settings)):
        return {**control.status(conn, _lock(settings)), "note": "已經在出題了"}
    free = batch_mod.free_memory_pct()
    if free is not None and free < batch_mod.MIN_FREE_PCT:
        raise HTTPException(status.HTTP_409_CONFLICT,
                            f"Mac 的記憶體只剩 {free}%（需要 {batch_mod.MIN_FREE_PCT}%），可能正在用 Android Studio 或其他大程式")
    until = control.request_start(conn, datetime.now())
    started = control.kick()
    note = f"開始出題，最晚到 {until.strftime('%H:%M')}" if started else "已送出，Mac 會在 15 分鐘內開始"
    return {**control.status(conn, _lock(settings)), "waiting": True, "note": note}


@app.post("/batch/stop")
def batch_stop(conn: Conn, settings: Annotated[Settings, Depends(get_settings)]) -> dict:
    """Ends the run in progress after the item it is on. Tonight's 02:00 run still happens."""
    control.request_stop(conn, datetime.now())
    running = control.is_running(_lock(settings))
    return {**control.status(conn, _lock(settings)),
            "note": "目前沒有在出題" if not running else "做完目前這一題就停（約 1 分鐘）" if
                    control.skipping(conn, datetime.now()) else "做完目前這一題就停（約 1 分鐘）；今晚 02:00 照常出題"}


@app.post("/batch/skip-tonight")
def batch_skip_tonight(conn: Conn, settings: Annotated[Settings, Depends(get_settings)]) -> dict:
    """No generation until 06:30 (#36): the Mac's memory is needed for something else. Ends by itself."""
    control.skip_tonight(conn, datetime.now())
    s = control.status(conn, _lock(settings))
    return {**s, "note": "今晚不出題" + ("；做完目前這一題就停（約 1 分鐘）" if s["running"] else "") + "，之後自動恢復"}


@app.post("/batch/resume-tonight")
def batch_resume_tonight(conn: Conn, settings: Annotated[Settings, Depends(get_settings)]) -> dict:
    control.resume_tonight(conn)
    return {**control.status(conn, _lock(settings)), "note": "已恢復，今晚 02:00–06:30 照常出題"}


# ── helpers ─────────────────────────────────────────────────────────────────


def _word_level(d: Dictionary | None, word: str) -> str | None:
    if d is None:
        return None
    try:
        row = d.conn.execute("SELECT level FROM entries WHERE word = ?", (word,)).fetchone()
    except sqlite3.OperationalError:  # dictionary built before levels were added
        return None
    return row["level"] if row else None


def _as_written(r) -> str | None:
    if r.as_written and r.as_written.senses:
        s = r.as_written.senses[0]
        return f"{s.pos or ''} {'；'.join(s.meanings[:3])}".strip()
    return None


def _word_out(conn: sqlite3.Connection, d: Dictionary | None, w: sqlite3.Row) -> WordOut:
    edges = conn.execute("SELECT * FROM edges WHERE word_id = ? ORDER BY id", (w["id"],)).fetchall()
    entry = d.lookup(w["lemma"]).lemma if d else None
    return WordOut(
        id=w["id"], lang=w["lang"], lemma=w["lemma"], pos=w["pos"], phonetic=w["phonetic"],
        senses=json.loads(w["senses_json"] or "[]"), def_source=w["def_source"], enriched=bool(w["enriched"]),
        updated_at=w["updated_at"], status=w["status"], level=_word_level(d, w["lemma"]),
        forms=entry.forms if entry else {},
        edges=[EdgeOut(id=e["id"], type=e["type"], target=e["target"], target_pos=e["target_pos"],
                       note_zh=e["note_zh"], example=e["example"], source=e["source"]) for e in edges],
    )


def _utc(ts: str) -> str:
    return datetime.fromisoformat(ts).astimezone(timezone.utc).isoformat(timespec="seconds")


def _level(conn: sqlite3.Connection, profile_id: str) -> LevelIO | None:
    v = repo.get_level(conn, profile_id)
    return LevelIO(**v) if v else None


def _batch_status(conn: sqlite3.Connection) -> BatchStatus:
    pending = conn.execute("SELECT COUNT(*) FROM job_requests WHERE status = 'pending'").fetchone()[0]
    r = conn.execute("SELECT * FROM batch_runs ORDER BY id DESC LIMIT 1").fetchone()
    relations = json.loads(r["notes"] or "{}").get("relations", 0) if r and (r["notes"] or "").startswith("{") else 0
    last = BatchRun(started_at=r["started_at"], finished_at=r["finished_at"], produced=r["produced"],
                    rejected=r["rejected"], relations=relations) if r else None
    return BatchStatus(pending_jobs=pending, last_run=last)


def _first_answer(conn: sqlite3.Connection, question_id: int) -> str | None:
    row = conn.execute(
        "SELECT chosen FROM attempts WHERE kind = 'question' AND question_id = ? ORDER BY answered_at LIMIT 1",
        (question_id,),
    ).fetchone()
    return row["chosen"] if row else None


def _grade(conn: sqlite3.Connection, a: AttemptIn) -> tuple[str | None, bool, int | None]:
    """Return (reject_reason, is_correct, review_item_to_update)."""
    if a.kind == "question":
        if a.question_id is None or a.chosen is None:
            return "question 作答需要 question_id 與 chosen", False, None
        q = conn.execute("SELECT answer, version, target_item_id FROM questions WHERE id = ? AND status='active'",
                         (a.question_id,)).fetchone()
        if q is None:
            return f"找不到題目 {a.question_id}", False, None
        if a.question_version is not None and a.question_version != q["version"]:
            return f"題目版本不符（手機 {a.question_version}，伺服器 {q['version']}）", False, None
        # Questions are immutable, so grading against this row matches what the phone showed.
        # Only questions that explicitly target an item move its schedule (reading mistakes do not).
        return None, a.chosen == q["answer"], q["target_item_id"]
    if a.review_item_id is None or a.self_grade is None:
        return "review 作答需要 review_item_id 與 self_grade", False, None
    if not conn.execute("SELECT 1 FROM review_items WHERE id = ?", (a.review_item_id,)).fetchone():
        return f"找不到複習項目 {a.review_item_id}", False, None
    return None, a.self_grade == "recalled", a.review_item_id


def _record_lookup(conn: sqlite3.Connection, d: Dictionary | None, lk: LookupIn,
                   server_time: str) -> LookupResultOut:
    existing = conn.execute("SELECT status, word_id FROM lookups WHERE client_uuid = ?", (lk.client_uuid,)).fetchone()
    if existing:
        return LookupResultOut(client_uuid=lk.client_uuid, status=existing["status"], word_id=existing["word_id"])
    # Dictionary facts are instant; only the 🤖 extensions (edges, unknown words) wait for the nightly batch.
    word_id = repo.ensure_word(conn, d, lk.lang, lk.raw_word) if d and lk.lang == "en" else None
    pack_id = lk.pack_id if lk.pack_id and conn.execute(
        "SELECT 1 FROM packs WHERE id = ?", (lk.pack_id,)).fetchone() else None
    lookup_status = "done" if word_id else "pending"
    conn.execute(
        """INSERT INTO lookups (client_uuid, lang, raw_word, context_sentence, pack_id, word_id, status,
                                created_at, processed_at)
           VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)""",
        (lk.client_uuid, lk.lang, lk.raw_word.strip(), lk.context_sentence, pack_id, word_id, lookup_status,
         server_time, server_time if word_id else None),
    )
    return LookupResultOut(client_uuid=lk.client_uuid, status=lookup_status, word_id=word_id)


def _review_items(conn: sqlite3.Connection, since: str | None) -> list[ReviewItemOut]:
    rows = conn.execute(
        """SELECT r.*, w.lemma FROM review_items r JOIN words w ON w.id = r.word_id
           WHERE r.updated_at >= ? AND NOT EXISTS (SELECT 1 FROM questions q
               WHERE q.target_item_id=r.id AND q.status!='active' AND q.stem=r.cloze) ORDER BY r.due_at, r.id""",
        (since or "",),
    ).fetchall()
    return [ReviewItemOut(
        id=r["id"], word_id=r["word_id"], lemma=r["lemma"], kind=r["kind"], sense_idx=r["sense_idx"],
        edge_id=r["edge_id"], cloze=r["cloze"], answer=r["answer"], context_sentence=r["context_sentence"],
        due_at=r["due_at"], interval_days=r["interval_days"], reps=r["reps"], lapses=r["lapses"],
        streak=r["streak"], familiar=bool(r["familiar"]), updated_at=r["updated_at"],
    ) for r in rows]

@app.get("/audio/{ident}")
def recording(ident: int, conn: Conn, settings: Annotated[Settings, Depends(get_settings)]):
    key = f"release:{settings.default_profile}:{ident:08d}"
    path = settings.db_path.parent / "audio" / f"{ident}.wav"
    if not conn.execute("SELECT 1 FROM settings WHERE key=?", (key,)).fetchone() or not path.is_file():
        raise HTTPException(404)
    return FileResponse(path, media_type="audio/wav")
