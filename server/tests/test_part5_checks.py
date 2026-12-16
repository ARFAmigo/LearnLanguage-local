"""Wrong answers caught by rules and proofreading, and review cards that get a new sentence (#34)."""


import pytest

from learnlang import db, part5, repo
from learnlang.dictionary import Dictionary
from learnlang.ollama import OllamaError
from learnlang.part5_checks import ProofOut, kept, problem, reads_right

from .conftest import DICT_PATH


@pytest.fixture
def d():
    if not DICT_PATH.exists():
        pytest.skip("需要 dict_en.sqlite")
    return Dictionary(DICT_PATH)


@pytest.mark.parametrize("stem, answer", [   # published questions found wrong in #33
    ("The company's revenue has been ____, leading to stricter approval processes.", "decline"),
    ("The issue can be ____ quickly and efficiently.", "accomplish"),
    ("It's a good idea to ____ the newsletter.", "subscribe"),
    ("It's important to ____ all the details in your itinerary.", "comply"),
    ("The company decided to ____ a new supplier for the office.", "vendor"),
    ("Our marketing team will be responsible for ____ the schedule.", "organize"),
    ("The company should consider ____ the product description.", "revise"),
    ("The team proposed a ____ in the number of cleaning rounds.", "increase"),
    ("The staff member is ____ to handle the situation.", "capable"),
    ("The supplier must ensure the quality of the products ____.", "which"),
])
def test_wrong_answers_are_caught(d, stem, answer):
    assert problem(d, stem, answer)


@pytest.mark.parametrize("stem, answer", [
    ("The meeting will be ____ until next week.", "postponed"),
    ("New employees are encouraged to ____ in the workshop.", "participate"),
    ("Employees must ____ with the new safety rules.", "comply"),
    ("The company decided to ____ its headquarters.", "relocate"),
    ("The team is responsible for the ____ of visitors.", "reception"),
    ("The new system is ____ efficient.", "highly"),
    ("The manager submitted an ____ to the contract.", "amendment"),
    ("The clinic offers a ____ discount to members.", "uniform"),
    ("The company will ____ improve its service.", "considerably"),
])
def test_good_answers_pass(d, stem, answer):
    assert problem(d, stem, answer) is None


def test_proofreading():
    s = "It is a good idea to subscribe the newsletter."
    assert not kept(s, "It is a good idea to subscribe to the newsletter.", "subscribe")
    assert not kept("They discuss the benefit of work.", "They discuss the quality of work.", "benefit")
    assert kept("Due to the delay, we notify the clients.", "Due to delay, we notify clients.", "notify")

    class LLM:
        def __init__(self, text): self.text = text

        def ask(self, *a, **k):
            if self.text is None:
                raise OllamaError("x")
            return ProofOut(corrected=self.text)
    assert reads_right(LLM("We notify the clients."), "We ____ the clients.", "notify")
    assert not reads_right(LLM("We inform the clients."), "We ____ the clients.", "notify")
    assert not reads_right(LLM(None), "We ____ the clients.", "notify")


def _pack(n: int, stem: str) -> dict:
    options = [{"text": t, "error_type": "none" if i == 0 else "nuance", "reason_zh": "原因"}
               for i, t in enumerate(("approve", "oppose", "ignore", "delay"))]
    return {"slug": f"p5-{n}", "genre": "part5", "scene": "x", "core_word": "approve", "title": "詞彙", "passage": "",
            "questions": [{"qtype": "form_cloze", "stem": stem, "options": options, "answer": "A",
                           "explanation_zh": "說明",
                           "target": {"lemma": "approve", "kind": "sense", "sense_idx": 0,
                                      "review": {"cloze": stem, "answer": "approve"}}}]}


def test_hidden_card_gets_a_sentence_from_a_good_question(tmp_path, d):
    conn = db.connect(tmp_path / "app.sqlite")
    with conn:
        repo.insert_pack(conn, d, "en-toeic", "en", _pack(1, "Bad sentence ____ here."), source="llm")
        conn.execute("UPDATE review_items SET reps = 2, due_at = '2030-01-01', updated_at = '2020'")
    assert repo.refresh_review_cards(conn) == 0 and repo.words_without_card(conn) == []
    assert "approve" in part5.used_cores(conn)

    with conn:
        conn.execute("UPDATE questions SET status = 'retired'")
        conn.execute("UPDATE packs SET status = 'retired'")
    assert repo.refresh_review_cards(conn) == 0            # nothing to swap in yet: the word is written again first
    assert repo.words_without_card(conn) == ["approve"]
    assert "approve" not in part5.used_cores(conn)

    with conn:
        repo.insert_pack(conn, d, "en-toeic", "en", _pack(2, "The manager will ____ the plan."), source="llm")
        assert repo.refresh_review_cards(conn) == 1
    card = conn.execute("SELECT * FROM review_items").fetchone()
    assert card["cloze"] == "The manager will ____ the plan." and card["answer"] == "approve"
    assert card["reps"] == 2 and card["due_at"] == "2030-01-01" and card["updated_at"] > "2020"
    assert repo.words_without_card(conn) == []
