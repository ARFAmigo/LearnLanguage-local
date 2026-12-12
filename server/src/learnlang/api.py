"""FastAPI app. Run (bound to localhost only; Tailscale serve exposes it to the phone):

    uv run uvicorn learnlang.api:app --host 127.0.0.1 --port 8000
"""

from __future__ import annotations

import json
import secrets
import sqlite3
from collections.abc import Iterator
from contextlib import asynccontextmanager
from datetime import date
from typing import Annotated, Literal

import httpx
from fastapi import Depends, FastAPI, HTTPException, Query, status
from fastapi.security import HTTPAuthorizationCredentials, HTTPBearer
from pydantic import AwareDatetime, BaseModel, Field

from learnlang import db, repo, srs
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


class SyncIn(BaseModel):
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


class SyncOut(BaseModel):
    server_time: str
    accepted_attempts: list[str]
    duplicate_attempts: list[str]
    rejected_attempts: list[Rejected]
    lookups: list[LookupResultOut]
    acked_pack_ids: list[int]
    review_items: list[ReviewItemOut]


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
        "reviews_due": conn.execute("SELECT COUNT(*) FROM review_items WHERE due_at <= ?",
                                    (date.today().isoformat(),)).fetchone()[0],
    }


@app.get("/packs")
def get_packs(conn: Conn, settings: Annotated[Settings, Depends(get_settings)],
              profile: str | None = None, limit: Annotated[int, Query(ge=1, le=20)] = 10) -> list[PackOut]:
    """Packs not yet acknowledged by the phone. Fetching again returns the same packs until /sync acks them."""
    rows = conn.execute(
        """SELECT * FROM packs WHERE profile = ? AND status IN ('ready', 'delivered')
           ORDER BY created_at, id LIMIT ?""",
        (profile or settings.default_profile, limit),
    ).fetchall()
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
                ) for q in qs],
            ))
            if p["status"] == "ready":
                conn.execute("UPDATE packs SET status = 'delivered', delivered_at = ? WHERE id = ?",
                             (db.now_iso(), p["id"]))
    return packs


@app.post("/sync")
def sync(body: SyncIn, conn: Conn, d: Dict) -> SyncOut:
    """Upload offline answers, lookups and pack acks. Safe to resend: client_uuid makes every item idempotent."""
    server_time = db.now_iso()
    accepted, duplicate, rejected = [], [], []
    lookup_results = []
    acked = []

    with conn:  # one transaction: an attempt and its schedule update land together or not at all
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
        server_time=server_time,
        accepted_attempts=accepted,
        duplicate_attempts=duplicate,
        rejected_attempts=rejected,
        lookups=lookup_results,
        acked_pack_ids=acked,
        review_items=_review_items(conn, body.since),
    )


@app.get("/words")
def get_words(conn: Conn, lang: str = "en", since: str | None = None) -> WordsOut:
    server_time = db.now_iso()
    rows = conn.execute(
        "SELECT * FROM words WHERE lang = ? AND updated_at >= ? ORDER BY id", (lang, since or "")
    ).fetchall()
    words = []
    for w in rows:
        edges = conn.execute("SELECT * FROM edges WHERE word_id = ? ORDER BY id", (w["id"],)).fetchall()
        words.append(WordOut(
            id=w["id"], lang=w["lang"], lemma=w["lemma"], pos=w["pos"], phonetic=w["phonetic"],
            senses=json.loads(w["senses_json"] or "[]"), def_source=w["def_source"], enriched=bool(w["enriched"]),
            updated_at=w["updated_at"],
            edges=[EdgeOut(id=e["id"], type=e["type"], target=e["target"], target_pos=e["target_pos"],
                           note_zh=e["note_zh"], example=e["example"], source=e["source"]) for e in edges],
        ))
    return WordsOut(server_time=server_time, words=words)


@app.post("/jobs/packs", status_code=status.HTTP_202_ACCEPTED)
def request_packs(body: JobIn, conn: Conn, settings: Annotated[Settings, Depends(get_settings)]) -> dict:
    """Only queues a request for the nightly batch. Never starts Ollama during the day."""
    payload = {"profile": body.profile or settings.default_profile, "count": body.count}
    with conn:
        job_id = conn.execute(
            "INSERT INTO job_requests (kind, payload_json, requested_at) VALUES ('generate_packs', ?, ?)",
            (json.dumps(payload), db.now_iso()),
        ).lastrowid
    return {"job_id": job_id, "status": "pending", "note": "將在夜間批次處理"}


# ── helpers ─────────────────────────────────────────────────────────────────


def _grade(conn: sqlite3.Connection, a: AttemptIn) -> tuple[str | None, bool, int | None]:
    """Return (reject_reason, is_correct, review_item_to_update)."""
    if a.kind == "question":
        if a.question_id is None or a.chosen is None:
            return "question 作答需要 question_id 與 chosen", False, None
        q = conn.execute("SELECT answer, version, target_item_id FROM questions WHERE id = ?",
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
           WHERE r.updated_at >= ? ORDER BY r.due_at, r.id""",
        (since or "",),
    ).fetchall()
    return [ReviewItemOut(
        id=r["id"], word_id=r["word_id"], lemma=r["lemma"], kind=r["kind"], sense_idx=r["sense_idx"],
        edge_id=r["edge_id"], cloze=r["cloze"], answer=r["answer"], context_sentence=r["context_sentence"],
        due_at=r["due_at"], interval_days=r["interval_days"], reps=r["reps"], lapses=r["lapses"],
        streak=r["streak"], familiar=bool(r["familiar"]), updated_at=r["updated_at"],
    ) for r in rows]
