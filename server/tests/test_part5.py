"""Part 5 standalone questions with a fake model (no Ollama needed)."""

import random
import re

import pytest

from learnlang import db, repo, stock
from learnlang.dictionary import Dictionary
from learnlang.generator import BlindOut, FormQOut, PackRejected, Plan
from learnlang.ollama import OllamaError
from learnlang.part5 import GrammarOut, Part5Generator, VocabExplainOut, VocabStemOut, kind_for
from learnlang.profiles import load_profile
from learnlang.validate import LETTERS

from .conftest import DICT_PATH

EXPLAIN = "這句是說客戶要求我們先核准修改後的條款，所以要選意思是核准的字。"


class FakeLLM:
    model = "fake"

    def __init__(self, correct: str, grammar_options: list[str] | None = None):
        self.correct, self.grammar_options = correct, grammar_options or ["by", "in", "on", "at"]

    def ask(self, out, system, user, temperature, seed=None, retries=1):
        if out is VocabStemOut:
            return VocabStemOut(stem="The client asked us to ____ the revised terms before Friday.",
                                correct="approve", alt_1="oppose", alt_2="approval", alt_3="discuss",
                                alt_4="ignore", alt_5="xqzv")
        if out is VocabExplainOut:
            a, b, c = re.findall(r"^[123]\. (.+)$", user, re.MULTILINE)
            return VocabExplainOut(explanation_zh=EXPLAIN, reason_1_zh=f"{a} 意思不對",
                                   reason_2_zh=f"{b} 意思不對", reason_3_zh=f"{c} 意思不對")
        if out is GrammarOut:
            c, *wrong = self.grammar_options
            return GrammarOut(stem="Please submit the report ____ Friday.", verb="", correct=c,
                              explanation_zh="by 表示期限，在某時間之前完成，所以選 by。", d1_text=wrong[0],
                              d1_reason_zh="不表示期限", d2_text=wrong[1], d2_reason_zh="不表示期限",
                              d3_text=wrong[2], d3_reason_zh="不表示期限")
        if out is BlindOut:
            options = dict(re.findall(r"^([ABCD])\. (.+)$", user, re.MULTILINE))
            return BlindOut(reasoning="clue", answer=next(l for l, t in options.items() if t == self.correct))
        raise OllamaError(out.__name__)


@pytest.fixture
def d():
    if not DICT_PATH.exists():
        pytest.skip("需要 dict_en.sqlite")
    return Dictionary(DICT_PATH)


def plan(core="approve"):
    profile = load_profile("en-toeic")
    return Plan(core=core, review=[], genre="email", scene=profile.scenes[0], seed=1, level="B1")


def test_vocab_item_uses_dictionary_checked_distractors(d):
    g = Part5Generator(FakeLLM("approve"), d, load_profile("en-toeic"), random.Random(1))
    item = g.generate_item(plan(), "vocab")
    q = item["questions"][0]
    texts = [o["text"] for o in q["options"]]
    assert item["genre"] == "part5" and item["passage"] == "" and item["title"] == "詞彙"
    assert q["options"][LETTERS.index(q["answer"])]["text"] == "approve"
    assert "approval" not in texts and "xqzv" not in texts  # same family / not a word
    assert len(set(texts)) == 4
    assert sum(t in {"oppose", "discuss", "ignore"} for t in texts) <= 1  # at most one model look-alike


def test_grammar_options_must_come_from_closed_set(d):
    g = Part5Generator(FakeLLM("by"), d, load_profile("en-toeic"), random.Random(1))
    q = g.generate_item(plan(), "grammar", "preposition")["questions"][0]
    assert q["options"][LETTERS.index(q["answer"])]["text"] == "by" and q["target"] is None
    bad = Part5Generator(FakeLLM("by", ["by", "in", "on", "submitted"]), d, load_profile("en-toeic"),
                         random.Random(1))
    with pytest.raises(PackRejected):
        bad.generate_item(plan(), "grammar", "preposition")


def test_rotation_mixes_kinds():
    kinds = [kind_for(i) for i in range(10)]
    assert {"form", "vocab", "grammar"} == set(kinds) and kinds[0] != kinds[1]


def test_part5_stock_is_separate(tmp_path, d):
    conn = db.connect(tmp_path / "app.sqlite")
    g = Part5Generator(FakeLLM("by"), d, load_profile("en-toeic"), random.Random(1))
    with conn:
        repo.insert_pack(conn, d, "en-toeic", "en", g.generate_item(plan(), "grammar", "preposition"),
                         source="llm", model="fake")
    assert stock.unanswered(conn, "en-toeic", part5=True) == 1
    assert stock.unanswered(conn, "en-toeic") == 0
    assert stock.room(conn, "en-toeic", part5=True) == stock.DEFAULT_PART5_CAP - 1
    st = stock.stats(conn, "en-toeic")
    assert st["total"] == 0 and st["part5"]["unanswered"] == 1 and st["part5"]["by_kind"][0]["label"] == "文法"


@pytest.mark.parametrize("stem,group,answer,core,expected", [
    ("The update might ____ if untested.", "a", "dangerous", "dangerous", False),
    ("They must not ____ it.", "v", "approved", "approve", False),
    ("We need to ____ it.", "v", "approve", "approve", True),
    ("We need to ____ it.", "a", "dangerous", "dangerous", False),
    ("We look forward to ____.", "n", "delivery", "delivery", True),
    ("Please read the ____.", "adv", "quickly", "quickly", False),
    ("Please read the ____ report.", "a", "detailed", "detailed", True),
])
def test_vocab_slot(stem, group, answer, core, expected):
    from learnlang.part5 import _fits_slot
    assert _fits_slot(stem, group, answer, core) is expected


def test_form_without_four_forms_switches_to_vocab(d, monkeypatch):
    g = Part5Generator(FakeLLM("suite"), d, load_profile("en-toeic"), random.Random(1))
    monkeypatch.setattr(g, "_vocab_question", lambda plan: {"core": plan.core})
    item = g.generate_item(plan("suite"), "form")
    assert item["title"] == "詞彙" and item["questions"] == [{"core": "suite"}]


@pytest.mark.parametrize("point,options", [
    ("preposition", ["regarding", "concerning", "on", "at"]),
    ("conjunction", ["although", "though", "because", "if"]),
])
def test_similar_grammar_choices_rejected(d, point, options):
    g = Part5Generator(FakeLLM(options[0], options), d, load_profile("en-toeic"), random.Random(1))
    with pytest.raises(PackRejected):
        g.generate_item(plan(), "grammar", point)


def test_misaligned_reason():
    from learnlang.part5 import _reason_matches
    choices = {"components", "tomatoes", "breeds", "highs"}
    assert not _reason_matches("意思不對", "tomatoes", choices)
    assert not _reason_matches("breeds 指的是品種。", "tomatoes", choices)
    assert _reason_matches("tomatoes 是番茄。", "tomatoes", choices)


def test_second_sentence_rejected_before_blind_solve(d):
    g = Part5Generator(FakeLLM("approve"), d, load_profile("en-toeic"), random.Random(1))
    assert not g._blind_ok({"stem": "Please ____ it. We need it today."}, None)


def test_review_gate(tmp_path, d):
    from learnlang import batch
    from scripts.review_candidates import resolve
    conn = db.connect(tmp_path / "app.sqlite")
    profile = load_profile("en-toeic")
    item = Part5Generator(FakeLLM("by"), d, profile, random.Random(1)).generate_item(plan(), "grammar")
    with conn:
        batch.stage(conn, profile, "fake", item)
    key, raw = conn.execute("SELECT key,value_json FROM settings WHERE key LIKE 'candidate:%'").fetchone()
    assert stock.unanswered(conn, profile.id, True) == 0
    with pytest.raises(ValueError):
        resolve(conn, d, profile.id, key, raw+" ", True)
    resolve(conn, d, profile.id, key, raw, True)
    assert stock.unanswered(conn, profile.id, True) == 1
    assert stock.room(conn, profile.id, True) == stock.DEFAULT_PART5_CAP-1


def test_base_verb_explanation_cannot_teach_past_tense(d):
    g = Part5Generator(FakeLLM("implement"), d, load_profile("en-toeic"), random.Random(1))
    q = dict(stem="We decided to ____ the plan.", qtype="form_cloze", answer="A",
             options=[dict(text=w) for w in ("implement","implements","implemented","implementing")],
             explanation_zh="implement 是正確的過去式。")
    assert g._blind_ok(q, None)
    assert "原形" in q["explanation_zh"] and "過去式" not in q["explanation_zh"]
    q["stem"] = "We decided to **____** the plan."
    assert not g._blind_ok(q, None)
    q.update(stem="We decided to ____ the plan.", explanation_zh="implement 是正確的過去式。")
    q["options"][1]["text"] = "will implement"
    assert not g._blind_ok(q, None)
