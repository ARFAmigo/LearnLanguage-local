"""Main application database (app.sqlite): schema and connection helper."""

from __future__ import annotations

import sqlite3
from datetime import datetime, timezone
from pathlib import Path

SERVER_DIR = Path(__file__).resolve().parents[2]
DEFAULT_DB = SERVER_DIR / "data" / "app.sqlite"

SCHEMA_VERSION = 6

SCHEMA = """
CREATE TABLE words (
    id          INTEGER PRIMARY KEY,
    lang        TEXT NOT NULL,
    lemma       TEXT NOT NULL,
    pos         TEXT,
    phonetic    TEXT,
    reading     TEXT,                 -- reserved for Japanese
    senses_json TEXT,                 -- dictionary snapshot: [{"pos": "v.", "meanings": [...]}, ...]
    def_source  TEXT NOT NULL CHECK (def_source IN ('ecdict', 'llm', 'manual')),
    attrs_json  TEXT,
    enriched    INTEGER NOT NULL DEFAULT 0,
    status      TEXT NOT NULL DEFAULT 'learning' CHECK (status IN ('learning', 'known')),  -- set by the user
    status_at   TEXT,
    created_at  TEXT NOT NULL,
    updated_at  TEXT NOT NULL,
    UNIQUE (lang, lemma)
);

CREATE TABLE edges (
    id          INTEGER PRIMARY KEY,
    word_id     INTEGER NOT NULL REFERENCES words(id),
    type        TEXT NOT NULL CHECK (type IN ('family', 'nuance', 'contrast', 'collocation')),
    target      TEXT NOT NULL,
    target_pos  TEXT NOT NULL DEFAULT '',
    note_zh     TEXT,
    example     TEXT,
    source      TEXT NOT NULL CHECK (source IN ('dict', 'wordnet', 'llm', 'manual')),
    created_at  TEXT NOT NULL,
    UNIQUE (word_id, type, target, target_pos)
);

-- The unit that is actually scheduled: one sense of a word, or one edge.
CREATE TABLE review_items (
    id               INTEGER PRIMARY KEY,
    word_id          INTEGER NOT NULL REFERENCES words(id),
    kind             TEXT NOT NULL CHECK (kind IN ('sense', 'edge')),
    sense_idx        INTEGER,
    edge_id          INTEGER REFERENCES edges(id),
    cloze            TEXT NOT NULL,   -- retrieval prompt with ____
    answer           TEXT NOT NULL,
    context_sentence TEXT,
    due_at           TEXT NOT NULL,   -- local date YYYY-MM-DD
    interval_days    INTEGER NOT NULL DEFAULT 0,
    reps             INTEGER NOT NULL DEFAULT 0,
    lapses           INTEGER NOT NULL DEFAULT 0,
    streak           INTEGER NOT NULL DEFAULT 0,
    familiar         INTEGER NOT NULL DEFAULT 0,
    last_seen        TEXT,
    created_at       TEXT NOT NULL,
    updated_at       TEXT NOT NULL,
    CHECK ((kind = 'sense' AND sense_idx IS NOT NULL AND edge_id IS NULL)
        OR (kind = 'edge' AND edge_id IS NOT NULL AND sense_idx IS NULL))
);
CREATE UNIQUE INDEX uq_review_sense ON review_items(word_id, sense_idx) WHERE kind = 'sense';
CREATE UNIQUE INDEX uq_review_edge ON review_items(edge_id) WHERE kind = 'edge';
CREATE INDEX idx_review_due ON review_items(due_at);

CREATE TABLE packs (
    id           INTEGER PRIMARY KEY,
    slug         TEXT NOT NULL UNIQUE,
    profile      TEXT NOT NULL,
    genre        TEXT NOT NULL,
    scene        TEXT,
    core_word    TEXT,
    level        TEXT,              -- learner CEFR level the pack was written for (NULL: hand-made)
    title        TEXT,
    passage      TEXT NOT NULL,
    tokens_json  TEXT,                -- reserved for Japanese pre-tokenization
    source       TEXT NOT NULL CHECK (source IN ('manual', 'llm')),
    model        TEXT,
    status       TEXT NOT NULL DEFAULT 'ready'
                 CHECK (status IN ('ready', 'delivered', 'acked', 'retired', 'rejected')),
    created_at   TEXT NOT NULL,
    delivered_at TEXT,
    acked_at     TEXT
);

CREATE TABLE questions (
    id             INTEGER PRIMARY KEY,
    pack_id        INTEGER NOT NULL REFERENCES packs(id),
    version        INTEGER NOT NULL DEFAULT 1,
    qtype          TEXT NOT NULL CHECK (qtype IN ('form_cloze', 'context_cloze', 'comprehension')),
    stem           TEXT NOT NULL,
    options_json   TEXT NOT NULL,     -- [{"text", "error_type", "reason_zh"} x4]
    answer         TEXT NOT NULL CHECK (answer IN ('A', 'B', 'C', 'D')),
    explanation_zh TEXT NOT NULL,
    evidence       TEXT,
    stem_zh        TEXT,              -- 🤖 whole-sentence translation (Part 5); '' = tried and failed
    target_item_id INTEGER REFERENCES review_items(id),
    fingerprint    TEXT NOT NULL UNIQUE,
    status         TEXT NOT NULL DEFAULT 'active' CHECK (status IN ('active', 'flagged', 'retired')),
    replaces_id    INTEGER REFERENCES questions(id),
    created_at     TEXT NOT NULL
);

CREATE TABLE attempts (
    id               INTEGER PRIMARY KEY,
    client_uuid      TEXT NOT NULL UNIQUE,
    kind             TEXT NOT NULL CHECK (kind IN ('question', 'review')),
    question_id      INTEGER REFERENCES questions(id),
    question_version INTEGER,
    review_item_id   INTEGER REFERENCES review_items(id),
    chosen           TEXT,
    self_grade       TEXT CHECK (self_grade IN ('recalled', 'forgot')),
    is_correct       INTEGER NOT NULL,
    answered_at      TEXT NOT NULL,   -- client local time with UTC offset
    received_at      TEXT NOT NULL
);

CREATE TABLE lookups (
    id               INTEGER PRIMARY KEY,
    client_uuid      TEXT NOT NULL UNIQUE,
    lang             TEXT NOT NULL,
    raw_word         TEXT NOT NULL,
    context_sentence TEXT,
    pack_id          INTEGER REFERENCES packs(id),
    word_id          INTEGER REFERENCES words(id),
    status           TEXT NOT NULL DEFAULT 'pending' CHECK (status IN ('pending', 'done', 'failed')),
    created_at       TEXT NOT NULL,
    processed_at     TEXT
);

CREATE TABLE job_requests (
    id           INTEGER PRIMARY KEY,
    kind         TEXT NOT NULL,
    payload_json TEXT,
    status       TEXT NOT NULL DEFAULT 'pending' CHECK (status IN ('pending', 'done', 'skipped')),
    requested_at TEXT NOT NULL
);

CREATE TABLE batch_runs (
    id          INTEGER PRIMARY KEY,
    started_at  TEXT NOT NULL,
    finished_at TEXT,
    produced    INTEGER NOT NULL DEFAULT 0,
    rejected    INTEGER NOT NULL DEFAULT 0,
    notes       TEXT
);

-- small per-user values, e.g. key "level:en-toeic" → {"level": "B1", "source": "placement", "set_at": ...}
CREATE TABLE settings (
    key        TEXT PRIMARY KEY,
    value_json TEXT NOT NULL,
    updated_at TEXT NOT NULL
);
"""


def now_iso() -> str:
    return datetime.now(timezone.utc).isoformat(timespec="seconds")


def connect(path: Path = DEFAULT_DB) -> sqlite3.Connection:
    """Open the app database, creating the schema on first use."""
    path.parent.mkdir(parents=True, exist_ok=True)
    conn = sqlite3.connect(path, check_same_thread=False)  # one connection per request
    conn.row_factory = sqlite3.Row
    conn.execute("PRAGMA foreign_keys = ON")
    conn.execute("PRAGMA journal_mode = WAL")
    version = conn.execute("PRAGMA user_version").fetchone()[0]
    if version == 0:
        conn.executescript(SCHEMA)
        conn.execute(f"PRAGMA user_version = {SCHEMA_VERSION}")
        return conn
    if version == 1:
        conn.execute("ALTER TABLE packs ADD COLUMN core_word TEXT")
        conn.execute("PRAGMA user_version = 2")
        version = 2
    if version == 2:
        conn.execute("CREATE TABLE settings (key TEXT PRIMARY KEY, value_json TEXT NOT NULL, updated_at TEXT NOT NULL)")
        conn.execute("PRAGMA user_version = 3")
        version = 3
    if version == 3:
        conn.execute("ALTER TABLE words ADD COLUMN status TEXT NOT NULL DEFAULT 'learning' "
                     "CHECK (status IN ('learning', 'known'))")
        conn.execute("ALTER TABLE words ADD COLUMN status_at TEXT")
        # word payloads gained status/level/forms: make every phone download all words again
        conn.execute("UPDATE words SET updated_at = ?", (now_iso(),))
        conn.execute("PRAGMA user_version = 4")
        version = 4
    if version == 4:
        conn.execute("ALTER TABLE packs ADD COLUMN level TEXT")
        conn.execute("PRAGMA user_version = 5")
        version = 5
    if version == 5:
        conn.execute("ALTER TABLE questions ADD COLUMN stem_zh TEXT")
        conn.execute("PRAGMA user_version = 6")
        version = 6
    if version != SCHEMA_VERSION:
        raise RuntimeError(f"資料庫版本 {version} 與程式版本 {SCHEMA_VERSION} 不符，需要遷移")
    return conn
