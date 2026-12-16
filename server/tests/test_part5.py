"""Part 5 standalone questions with a fake model (no Ollama needed)."""

import random
import re

import pytest

from learnlang import db, repo, stock
from learnlang.dictionary import Dictionary
from learnlang.generator import BlindOut, FormQOut, PackRejected, Plan
from learnlang.ollama import OllamaError
from learnlang.part5 import FitOut, double_determiner, GrammarOut, Part5Generator, VocabExplainOut, VocabStemOut
from learnlang.part5_checks import ProofOut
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
            return VocabStemOut(stem="Before the meeting ends, the client asked us to ____ the revised terms of the supply contract.",
                                correct="approve", alt_1="oppose", alt_2="approval", alt_3="discuss",
                                alt_4="ignore", alt_5="xqzv")
        if out is VocabExplainOut:
            a, b, c = re.findall(r"^[123]\. (.+)$", user, re.MULTILINE)
            return VocabExplainOut(explanation_zh=EXPLAIN, reason_1_zh=f"{a} 意思不對",
                                   reason_2_zh=f"{b} 意思不對", reason_3_zh=f"{c} 意思不對")
        if out is GrammarOut:
            c, *wrong = self.grammar_options
            return GrammarOut(stem="Because the auditors arrive next week, please submit the quarterly report ____ Friday.", verb="", correct=c,
                              explanation_zh="by 表示期限，在某時間之前完成，所以選 by。", d1_text=wrong[0],
                              d1_reason_zh="不表示期限", d2_text=wrong[1], d2_reason_zh="不表示期限",
                              d3_text=wrong[2], d3_reason_zh="不表示期限")
        if out is FitOut:   # the single-answer check: only the right option works
            options = dict(re.findall(r"^([ABCD])\. (.+)$", user, re.MULTILINE))
            return FitOut(check_a="", check_b="", check_c="", check_d="",
                          fits=[l for l, t in options.items() if t == self.correct])
        if out is ProofOut:   # nothing to correct
            return ProofOut(corrected=user.splitlines()[-1])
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


def test_part5_stock_is_separate(tmp_path, d):
    conn = db.connect(tmp_path / "app.sqlite")
    g = Part5Generator(FakeLLM("by"), d, load_profile("en-toeic"), random.Random(1))
    with conn:
        item = g.generate_item(plan(), "grammar", "preposition")
        repo.insert_pack(conn, d, "en-toeic", "en", item, source="llm", model="fake")
    assert stock.unanswered(conn, "en-toeic", part5=True) == 1
    assert stock.unanswered(conn, "en-toeic") == 0
    assert stock.room(conn, "en-toeic", part5=True) == stock.DEFAULT_PART5_CAP - 1
    st = stock.stats(conn, "en-toeic")
    assert st["total"] == 0 and st["part5"]["unanswered"] == 1 and st["part5"]["by_kind"][0]["label"] == item["title"]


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
    q = dict(stem="After a long discussion, we decided to ____ the plan in every regional office.", qtype="form_cloze", answer="A",
             options=[dict(text=w) for w in ("implement","implements","implemented","implementing")],
             explanation_zh="implement 是正確的過去式。")
    assert g._blind_ok(q, None)
    assert "原形" in q["explanation_zh"] and "過去式" not in q["explanation_zh"]
    q["stem"] = "After a long discussion, we decided to **____** the plan in every regional office."
    assert not g._blind_ok(q, None)
    q.update(stem="After a long discussion, we decided to ____ the plan in every regional office.", explanation_zh="implement 是正確的過去式。")
    q["options"][1]["text"] = "will implement"
    assert not g._blind_ok(q, None)


# ── TOEIC word list, word families and leak checks (#3) ─────────────────────

from learnlang.part5 import echoes, family_of, leaks, load_families, pick_cores  # noqa: E402


def test_word_list_loads_families_without_duplicates():
    fams = load_families("en-toeic")
    assert len(fams) > 250
    assert ["succeed", "success", "successful", "successfully"] in fams
    assert all(len(f) == len(set(f)) for f in fams)
    assert family_of("approval", fams)[0] == "approve" and family_of("zzz", fams) == ["zzz"]


@pytest.mark.parametrize("stem,answer,family,expected", [
    ("The meeting covers the new downtown plans and ____.", "downtown", ["downtown"], True),
    ("The food must be ____ to protect the hotel's authenticity.", "authentic", ["authentic"], True),
    ("Tell us if any guests will be absent, as their ____ changes the count.", "absence", ["absence"], True),
    ("The ____ was proposed by the manager.", "proposal", ["propose", "proposal"], True),
    ("We received approximately 40 forms before the ____.", "approval", ["approve", "approval"], False),
    ("The new system has ____ reduced our costs.", "significantly", ["significant", "significance"], False),
])
def test_leaks(stem, answer, family, expected):
    assert leaks(stem, answer, family) is expected


def test_echoes():
    assert echoes("Keep the product and use it ____.", "it")
    assert echoes("Please send ____ the invoice by noon.", "send")
    assert not echoes("Please submit the report ____ Friday.", "by")


def test_pick_cores_prefers_lookups_and_skips_used_families():
    fams = [["approve", "approval"], ["succeed", "success"], ["ship", "shipment"], ["invoice"]]
    picked = pick_cores(fams, 3, {"approval"}, random.Random(1), prefer=["shipment", "sailor"])
    assert picked[0] == "shipment" and "approve" not in picked and "sailor" not in picked
    assert len({family_of(w, fams)[0] for w in picked}) == len(picked) == 3
    # the whole list used: start again rather than stop
    assert len(pick_cores(fams, 2, {"approve", "succeed", "ship", "invoice"}, random.Random(2))) == 2


class FamilyLLM(FakeLLM):
    def __init__(self, stem: str, options: list[str]):
        super().__init__(options[0])
        self.stem, self.options = stem, options

    def ask(self, out, system, user, temperature, seed=None, retries=1):
        if out is FormQOut:
            c, *wrong = self.options
            kw = {f"d{i}_{k}": v for i, w in enumerate(wrong, 1)
                  for k, v in (("text", w), ("error_type", "form"), ("reason_zh", f"{w} 詞性不對"))}
            return FormQOut(stem=self.stem, correct=c,
                            explanation_zh="空格在 has 和過去分詞之間，要用副詞修飾動詞，所以選副詞。", **kw)
        return super().ask(out, system, user, temperature, seed, retries)


def test_form_question_uses_a_word_family_with_three_parts_of_speech(d):
    g = Part5Generator(FakeLLM("x"), d, load_profile("en-toeic"), random.Random(1))
    options = g.family_options("succeed")
    assert options is not None and len(options) == 4
    from learnlang.enrich import _pos_group
    assert len({_pos_group(d, w) for w in options}) >= 3
    assert g.family_options("invoice") is None   # single word: no word-form question


def test_family_question_rejects_a_leaking_stem(d):
    profile = load_profile("en-toeic")
    probe = Part5Generator(FakeLLM("x"), d, profile, random.Random(1))
    options = probe.family_options("succeed")
    adverb = next(w for w in options if w.endswith("ly"))
    order = [adverb] + [w for w in options if w != adverb]
    good = Part5Generator(FamilyLLM("Thanks to careful planning, the team has ____ completed the annual audit of all branches.", order), d, profile, random.Random(1))
    item = good.generate_item(plan("succeed"), "form")
    q = item["questions"][0]
    assert item["title"] == "副詞" and {o["text"] for o in q["options"]} == set(options)
    leaking = Part5Generator(FamilyLLM("Our success shows that the team has ____ completed the annual audit of all branches.", order),
                             d, profile, random.Random(1))
    with pytest.raises(PackRejected):
        leaking.generate_item(plan("succeed"), "form")


def test_make_gives_each_kind_a_suitable_core(d, monkeypatch):
    g = Part5Generator(FakeLLM("x"), d, load_profile("en-toeic"), random.Random(1))
    monkeypatch.setattr(g, "generate_item", lambda p, kind, point: (p.core, kind, point))
    plans = [plan(w) for w in ("invoice", "succeed", "budget")]
    assert g.make("副詞", plans) == ("succeed", "form", "adv")
    assert g.make("詞彙", plans) == ("invoice", "vocab", "")
    assert g.make("連接詞", plans) == ("budget", "grammar", "conjunction") and not plans


def test_verb_slot_needs_verb_distractors(d):
    from learnlang.part5 import _groups, slot_group
    assert slot_group("It is essential to ____ our schedules.") == "v"
    assert slot_group("We discussed the ____ yesterday.") is None
    g = Part5Generator(FakeLLM("x"), d, load_profile("en-toeic"), random.Random(3))
    wrong = g._vocab_distractors("coordinate", "coordinate", "v", "B1", [])
    assert len(wrong) == 3 and all("v" in _groups(d, w) for w in wrong)


def test_double_determiner():
    assert double_determiner("checking the ____ equipment every week.", "their")
    assert not double_determiner("checking ____ equipment every week.", "their")
    assert not double_determiner("checking the ____ equipment every week.", "new")


def test_part5_no_cap_keeps_generating(tmp_path):
    from learnlang import batch, db as dbmod
    conn = dbmod.connect(tmp_path / "a.sqlite")
    stock.set_cap(conn, "en-toeic", 0, "2026-12-14T00:00:00+00:00", part5=True)
    assert stock.room(conn, "en-toeic", part5=True) is None
    assert batch._part5_room(conn, "en-toeic") == batch.PART5_NO_CAP_PLANS
    assert 0 in stock.PART5_CAP_CHOICES and 5000 in stock.CAP_CHOICES



class _Translator:
    def __init__(self, text):
        self.text = text

    def ask(self, out, system, user, temperature, seed=None, retries=1):
        if self.text is None:
            raise OllamaError("down")
        return out(zh=self.text)


def test_translate_keeps_only_chinese():
    from learnlang.part5 import translate
    assert translate(_Translator("我们重视职场平等。"), "We value equality at work.") == "我們重視職場平等。"
    assert translate(_Translator("We value equality at work."), "x") == ""   # not Chinese
    assert translate(_Translator(None), "x") == ""                            # model failed
    assert translate(_Translator("市場團隊需要準備プレゼンテーション資料"), "x") == ""  # Japanese slipped in
    assert translate(_Translator("在 TRADE SHOW 上，我們將展示新產品。"), "x") == ""      # English left in


def test_drafts_get_translations(tmp_path):
    import json
    from learnlang import part5
    conn = db.connect(tmp_path / "app.sqlite")
    q = {"stem": "Please submit it ____ Friday.", "answer": "A",
         "options": [{"text": t} for t in ("by", "in", "on", "at")]}
    with conn:
        conn.execute("INSERT INTO settings VALUES ('candidate:en-toeic:part5:x', ?, '')",
                     (json.dumps({"pack": {"questions": [q]}}),))
        [(kind, ref, row)] = part5.untranslated(conn, 5)
        assert kind == "draft" and part5.full_sentence(row) == "Please submit it by Friday."
        part5.save_translation(conn, kind, ref, "請在週五前交。")
    assert part5.untranslated(conn, 5) == []



def test_short_sentences_and_second_answers_are_rejected(d):
    from learnlang.part5 import single_answer, vet, word_count
    g = Part5Generator(FakeLLM("approve"), d, load_profile("en-toeic"), random.Random(1))
    assert word_count("The hotel can ____ a taxi for you.") == 8
    assert not g._blind_ok({"stem": "The hotel can ____ a taxi for you.", "options": [], "answer": "A"}, None)

    class Both:   # the model says B also works
        def ask(self, out, *a, **k):
            return FitOut(check_a="", check_b="", check_c="", check_d="", fits=["A", "B"])
    q = {"stem": "Because the weather was bad, the organizers decided to ____ the outdoor event until next month.",
         "answer": "A", "options": [{"text": t} for t in ("postpone", "delay", "attend", "cancel")]}
    assert not single_answer(Both(), q)
    pack = {"core_word": "postpone", "questions": [q]}
    assert vet(Both(), pack, []) == "second answer"

    class Neither:   # the model says not even the key works
        def ask(self, out, *a, **k):
            return FitOut(check_a="", check_b="", check_c="", check_d="", fits=[])
    assert vet(Neither(), pack, []) == "second answer"
    assert vet(FakeLLM("postpone"), pack, []) is None
    assert vet(FakeLLM("postpone"), {"questions": [dict(q, stem="We will ____ it soon.")]}, []) == "too short"


def test_batch_publishes_good_drafts_and_drops_bad_ones(tmp_path, d, monkeypatch):
    from learnlang import batch
    conn = db.connect(tmp_path / "app.sqlite")
    profile = load_profile("en-toeic")
    g = Part5Generator(FakeLLM("by"), d, profile, random.Random(1))
    good = g.generate_item(plan(), "grammar")
    short = g.generate_item(plan(), "grammar")
    short["questions"][0]["stem"] = "Send it ____ Friday."
    with conn:
        batch.stage(conn, profile, "fake", good)
        batch.stage(conn, profile, "fake", short)
        conn.execute("UPDATE words SET enriched = 1")
    monkeypatch.setattr(batch, "_part5_room", lambda *a: 0)          # no new Part 5 tonight
    monkeypatch.setattr(batch, "plan_packs", lambda *a, **k: [])
    llm = FakeLLM("by")
    llm.unload = lambda: None
    summary = batch.run(conn, d, profile, llm, 0, random.Random(0), budget_s=600)
    assert summary["drafts_published"] == 1 and summary["drafts_dropped"] == 1
    assert stock.unanswered(conn, profile.id, part5=True) == 1
    assert not conn.execute("SELECT 1 FROM settings WHERE key GLOB 'candidate:*:part5:*'").fetchone()
