"""Word-web relations with a fake model."""

import pytest

from learnlang import db, enrich, repo
from learnlang.dictionary import Dictionary

from .conftest import DICT_PATH


@pytest.fixture
def d():
    if not DICT_PATH.exists():
        pytest.skip("需要 dict_en.sqlite")
    return Dictionary(DICT_PATH)


PROPOSALS = {
    "Candidates:": ("decision", "We made a decision yesterday.", "decidedly", "It is decidedly better."),
    "phrases of 2 to 4 words": ("decide on", "We need to decide on a vendor.", "make up", "Please make up your mind."),
    "near-synonyms": ("determine", "The board will determine the budget.", "eat", "We eat lunch at noon every day."),
    "opposite": ("hesitate", "Do not hesitate to contact me.", "xyzzyq", "The xyzzyq was very good today."),
}


class FakeLLM:
    model = "fake"

    def __init__(self):
        self.calls = []

    def ask(self, out, system, user, temperature, seed=None, retries=1):
        self.calls.append(out.__name__)
        if out is enrich.PhraseZhOut:
            return out(phrase_1_zh="决定、选定", phrase_2_zh="")
        for key, (a, ea, b, eb) in PROPOSALS.items():
            if key in user:
                return out(item_1=a, example_1=ea, item_2=b, example_2=eb)
        raise AssertionError(user)


def test_checks(d):
    ok = lambda kind, t, ex="It is used in this sentence here: {t}.": enrich.check_relation(
        d, "decide", kind, t, "中文說明", ex.format(t=t))
    assert ok("family", "decision") is None
    assert ok("family", "banana") == "not the same word family"
    assert ok("family", "decided") == "same word"            # an inflection is not a new word
    assert ok("collocation", "decide on") is None
    assert ok("collocation", "make up") == "collocation does not contain the word"
    assert ok("nuance", "determine") is None                   # 決定 / 確定 share 定
    assert ok("nuance", "eat") == "meanings do not overlap"
    assert ok("contrast", "xyzzyq") == "not in the dictionary"
    assert enrich.check_relation(d, "decide", "family", "decision", "decision", "We made a decision.") \
        == "note is not Chinese"
    assert enrich.check_relation(d, "decide", "family", "decision", "名詞：決定", "The plan was approved by everyone.") \
        == "example does not use the target"


def test_enrich_word_stores_checked_relations(d, tmp_path):
    conn = db.connect(tmp_path / "app.sqlite")
    with conn:
        wid = repo.ensure_word(conn, d, "en", "decide")
        n = enrich.enrich_word(conn, d, FakeLLM(), wid)
    edges = {(r["type"], r["target"]) for r in conn.execute("SELECT type, target FROM edges")}
    assert edges == {("family", "decision"), ("family", "decidedly"), ("collocation", "decide on"),
                     ("nuance", "determine"), ("contrast", "hesitate")} and n == 5
    assert conn.execute("SELECT source FROM edges").fetchone()[0] == "llm"
    note = conn.execute("SELECT note_zh FROM edges WHERE target = 'decision'").fetchone()[0]
    assert "決定" in note  # dictionary meaning
    phrase_note = conn.execute("SELECT note_zh FROM edges WHERE target = 'decide on'").fetchone()[0]
    assert phrase_note == "決定、選定"  # model's Chinese, converted to Taiwan Traditional
    assert conn.execute("SELECT enriched FROM words WHERE id = ?", (wid,)).fetchone()[0] == 1
    assert enrich.words_to_enrich(conn, 10) == []  # done once


def test_known_words_are_skipped(d, tmp_path):
    conn = db.connect(tmp_path / "app.sqlite")
    with conn:
        a = repo.ensure_word(conn, d, "en", "decide")
        b = repo.ensure_word(conn, d, "en", "postpone")
        conn.execute("UPDATE words SET status = 'known' WHERE id = ?", (a,))
    assert enrich.words_to_enrich(conn, 10) == [b]


def test_notes_and_contrast(d):
    assert "把手" not in enrich._dict_note(d, "handle", prefer="v")
    assert "書" not in (enrich._dict_note(d, "booking") or "")
    ex = "We will {t} it next week."
    assert enrich.check_relation(d, "forecast", "contrast", "predict", "中文說明", ex.format(t="predict")) \
        == "looks like a synonym, not a contrast"
