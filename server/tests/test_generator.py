"""Generator and batch logic with a fake model (no Ollama needed)."""

import random
import re
from datetime import datetime

import pytest

from learnlang import batch, db
from learnlang.dictionary import Dictionary
from learnlang.ollama import OllamaError
from learnlang.generator import (BlindOut, ComprehensionQOut, ConnectorQOut, FormQOut, Generator, PackRejected,
                                 PassageOut, Plan)
from learnlang.profiles import load_profile
from learnlang.validate import LETTERS

from .conftest import DICT_PATH

PASSAGE = (
    "Hi Daniel,\n\nThank you for the quick reply about the March order. Our finance team reviewed the invoice "
    "this morning and found two problems. The unit price for the cables is higher than the price in our contract, "
    "and the shipping fee was charged twice. Therefore, we cannot approve the payment yet. Could you send a "
    "corrected invoice by Friday? Please also confirm that the remaining boxes will arrive at our Taipei warehouse "
    "next Tuesday, because our production line needs the parts for a pilot build. If the delivery date changes, "
    "let me know as soon as possible so that we can adjust our schedule. We value our partnership and want to "
    "close this order smoothly before the end of the quarter. Thank you again for your help with this matter.\n\n"
    "Best regards,\nMei-Ling Chen\nPurchasing Department"
)
EVIDENCE = "Could you send a corrected invoice by Friday?"


class FakeLLM:
    model = "fake"

    def __init__(self, blind_wrong: bool = False, synonym: bool = False):
        self.blind_wrong, self.synonym = blind_wrong, synonym
        self.calls: list[str] = []
        self.correct_texts = {"invoice", "Therefore", "A revised invoice should be sent before the weekend."}

    def ask(self, out, system, user, temperature, seed=None, retries=1):
        self.calls.append(out.__name__)
        if out is PassageOut:
            return PassageOut(title="Corrected invoice", passage=PASSAGE, transition="Therefore")
        if out is FormQOut:
            return FormQOut(stem="Please attach the ____ to your expense report.", correct="invoice",
                            explanation_zh="这里需要名词。冠词 the 后面接单数名词 invoice，表示那张发票。", d1_text="invoiced", d1_error_type="form",
                            d1_reason_zh="过去式", d2_text="invoicing", d2_error_type="form", d2_reason_zh="动名词",
                            d3_text="invoices", d3_error_type="form", d3_reason_zh="冠词 the 后语意不对")
        if out is ConnectorQOut:
            first = "Consequently" if self.synonym else "However"
            return ConnectorQOut(explanation_zh="前句说发票有两个问题，后句说无法付款，是因果关系，所以用 Therefore。", d1_text=first, d1_error_type="contrast",
                                 d1_reason_zh="转折", d2_text="Meanwhile", d2_error_type="contrast", d2_reason_zh="同时",
                                 d3_text="For example", d3_error_type="contrast", d3_reason_zh="举例")
        if out is ComprehensionQOut:
            return ComprehensionQOut(stem="What does Ms. Chen ask Daniel to do?",
                                     correct="A revised invoice should be sent before the weekend.",
                                     evidence=EVIDENCE, explanation_zh="原文要求週五前寄送更正发票，正解把 by Friday 换成 before the weekend。",
                                     d1_text="Lower the shipping fee next year.", d1_reason_zh="没提到",
                                     d2_text="Visit the Taipei warehouse.", d2_reason_zh="没提到",
                                     d3_text="Cancel the March order.", d3_reason_zh="没提到")
        if out is BlindOut:
            options = dict(re.findall(r"^([ABCD])\. (.+)$", user, re.MULTILINE))
            key = next(l for l, t in options.items() if t in self.correct_texts)
            if self.blind_wrong:
                key = next(l for l in LETTERS if l != key)
            return BlindOut(reasoning="clue", answer=key)
        raise OllamaError(f"fake model does not answer {out.__name__}")

    def unload(self):
        self.calls.append("unload")


@pytest.fixture
def d():
    if not DICT_PATH.exists():
        pytest.skip("需要 dict_en.sqlite")
    return Dictionary(DICT_PATH)


def plan():
    profile = load_profile("en-toeic")
    return Plan(core="invoice", review=["approve", "warehouse", "nonexistentword"], genre="email",
                scene=profile.scenes[1], seed=1)


def test_generates_valid_pack(d):
    gen = Generator(FakeLLM(), d, load_profile("en-toeic"), random.Random(3))
    pack = gen.generate(plan())
    assert pack["passage"].count("[[B1]]") == 1 and "Therefore" not in pack["passage"]
    assert pack["review_words"] == ["approve", "warehouse"]  # words missing from the text are dropped
    form, conn_q, comp = pack["questions"]
    assert form["options"][LETTERS.index(form["answer"])]["text"] == "invoice"
    assert conn_q["options"][LETTERS.index(conn_q["answer"])]["text"] == "Therefore"
    assert comp["evidence"] == EVIDENCE
    # Chinese is converted to Taiwan Traditional
    assert "這裡需要名詞" in form["explanation_zh"]
    assert form["target"]["kind"] == "sense"  # answer is the core word itself


def test_answer_positions_are_shuffled(d):
    letters = set()
    for seed in range(8):
        pack = Generator(FakeLLM(), d, load_profile("en-toeic"), random.Random(seed)).generate(plan())
        letters |= {q["answer"] for q in pack["questions"]}
    assert len(letters) >= 3


def test_blind_check_failure_rejects_pack(d):
    with pytest.raises(PackRejected):
        Generator(FakeLLM(blind_wrong=True), d, load_profile("en-toeic"), random.Random(1)).generate(plan())


def test_synonym_distractor_is_rejected(d):
    llm = FakeLLM(synonym=True)  # "Consequently" would also be correct where "Therefore" was
    with pytest.raises(PackRejected):
        Generator(llm, d, load_profile("en-toeic"), random.Random(1)).generate(plan())
    assert "BlindOut" not in llm.calls[llm.calls.index("ConnectorQOut"):][:1]


def test_batch_run_stages_packs_and_unloads(d, tmp_path, monkeypatch):
    conn = db.connect(tmp_path / "app.sqlite")
    from learnlang import stock
    stock.set_cap(conn, "en-toeic", 0, "2026-12-13T00:00:00+00:00", part5=True)  # Part 5 off: packs only
    monkeypatch.setattr(batch, "plan_packs", lambda *a, **k: [plan()])
    llm = FakeLLM()
    summary = batch.run(conn, d, load_profile("en-toeic"), llm, 1, random.Random(0))
    assert summary["produced"] == 1 and llm.calls[-1] == "unload"
    assert conn.execute("SELECT COUNT(*) FROM packs").fetchone()[0] == 0
    assert conn.execute("SELECT COUNT(*) FROM questions").fetchone()[0] == 0
    assert conn.execute("SELECT COUNT(*) FROM settings WHERE key LIKE 'candidate:%'").fetchone()[0] == 1
    assert conn.execute("SELECT produced FROM batch_runs").fetchone()[0] == 1


def test_decide(tmp_path):
    conn = db.connect(tmp_path / "app.sqlite")
    day, night = datetime(2026, 12, 12, 15, 0), datetime(2026, 12, 13, 2, 30)
    assert not batch.decide(conn, day, free_pct=60).run  # no request, daytime
    assert batch.decide(conn, night, free_pct=10).run  # night + nothing in stock
    conn.execute("INSERT INTO job_requests (kind, payload_json, requested_at) "
                 "VALUES ('generate_packs', '{\"count\": 5}', '2026-12-12T14:00:00+00:00')")
    assert not batch.decide(conn, day, free_pct=20).run  # requested, but Android Studio is eating memory
    d1 = batch.decide(conn, day, free_pct=50)
    assert d1.run and d1.count == batch.MAX_PER_RUN  # as many as fit in the time
    # a pre-bed run already happened for this request: the rest waits for the night
    conn.execute("INSERT INTO batch_runs (started_at) VALUES ('2026-12-12T15:00:00+00:00')")
    assert not batch.decide(conn, day, free_pct=50).run
    assert batch.decide(conn, night, free_pct=50).run


def test_cap_stops_generation(d, tmp_path, monkeypatch):
    conn = db.connect(tmp_path / "app.sqlite")
    night = datetime(2026, 12, 13, 2, 30)
    from learnlang import stock
    stock.set_cap(conn, "en-toeic", 3, "2026-12-13T00:00:00+00:00")
    monkeypatch.setattr(batch, "_part5_room", lambda *a: 0)   # Part 5 full: this test is about the reading cap
    monkeypatch.setattr(batch, "plan_packs", lambda *a, **k: [plan(), plan(), plan()])
    with conn:
        conn.execute("UPDATE words SET enriched = 1")
    assert batch.decide(conn, night, free_pct=50).count == batch.MAX_PER_RUN  # empty stock
    summary = batch.run(conn, d, load_profile("en-toeic"), FakeLLM(), 3, random.Random(0), budget_s=600)
    assert summary["produced"] == 1  # 3 questions fill a cap of 3
    conn.execute("UPDATE words SET enriched = 1")
    assert not batch.decide(conn, night, free_pct=50).run  # full, and no words left to enrich


def test_budget():
    assert batch.budget_seconds(datetime(2026, 12, 13, 2, 0)) == 270 * 60
    assert batch.budget_seconds(datetime(2026, 12, 13, 5, 0)) == 90 * 60   # must stop at 06:30
    assert batch.budget_seconds(datetime(2026, 12, 13, 6, 40)) == batch.DAY_BUDGET_S  # after the window
    assert batch.budget_seconds(datetime(2026, 12, 12, 23, 0)) == 90 * 60
    assert not batch.in_night(datetime(2026, 12, 13, 6, 30)) and batch.in_night(datetime(2026, 12, 13, 6, 29))
