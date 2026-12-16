import random
import re
from types import SimpleNamespace

import pytest

from learnlang import part6, refill
from learnlang.dictionary import Dictionary
from learnlang.part5 import _groups, load_families
from tests.conftest import DICT_PATH

EMAIL = [
    "We are planning to replace the printers on the third floor next week.",
    "The current machines have failed several times during the past month.",
    "The technicians need about three hours to finish the work on Tuesday.",
    "Therefore, the print room will close at noon on that day.",
    "Please submit any urgent documents to the front desk before ten.",
    "The staff there can print them while you wait for your copies.",
    "All old machines must be returned to the supplier by Friday.",
    "The supplier will provide a detailed report after the first inspection.",
    "Your cooperation helps us finish the project on schedule this month.",
    "Contact the office manager if you have any questions about the plan.",
]
WRONG = ["The garage on Main Street has twenty free spaces today.",
         "The marketing team received a regional prize last night.",
         "Soup and sandwiches are served on the second floor daily."]


@pytest.fixture(scope="module")
def d():
    if not DICT_PATH.exists():
        pytest.skip("需要先執行 scripts/import_ecdict.py 產生 dict_en.sqlite")
    return Dictionary(DICT_PATH)


def _ask(cls, prompt):
    if cls is part6.Email:
        return cls(**{f"s{i}": s for i, s in enumerate(EMAIL, 1)})
    return cls(wrong1=WRONG[0], wrong2=WRONG[1], wrong3=WRONG[2])


def _generate(d, blind=lambda item, q: None, seed=1):
    scene = SimpleNamespace(en="office maintenance", zh="行政維修")
    return part6.generate(_ask, blind, scene, random.Random(seed), d, load_families())


def test_a_set_has_four_mixed_blanks_and_rebuilds_the_email(d):
    keys = set()
    for seed in range(12):
        item = _generate(d, seed=seed)
        refill.validate(item)
        text = item["passage"]
        for q in item["questions"]:
            keys.add(q["key"])
            text = text.replace(q["text"], q["choices"]["ABCD".index(q["key"])])
        assert re.sub(r"\s+", " ", text) == " ".join(EMAIL)
        # connector, word form, verb and sentence each once
        assert sum(q["choices"][0].endswith(".") for q in item["questions"]) == 1
        assert sum("Therefore" in q["choices"] for q in item["questions"]) == 1
    assert len(keys) == 4


def test_connector_choices_never_have_a_close_meaning():
    rng = random.Random(3)
    for relation, (_, _, words) in part6.CONNECTORS.items():
        for _ in range(20):
            [blank] = part6.connector_candidates(["First one.", f"{words[0]}, it works."], rng)
            banned = {w for r in part6.CLOSE.get(relation, set()) | {relation}
                      for w in (part6.CONNECTORS[r][2] if r in part6.CONNECTORS else part6.WRONG_ONLY[r])}
            assert len(set(blank["wrong"])) == 3 and not banned & set(blank["wrong"])


def test_word_form_choices_are_other_parts_of_speech(d):
    families = load_families()
    [blank] = part6.form_candidates(["We will send more information by Friday."], d, families)
    assert blank["correct"] == "information" and "名詞" in blank["note"]
    assert all(not _groups(d, w) & {"n"} for w in blank["wrong"])
    # an adjective fits before a noun too; a word used elsewhere in the email shows the answer
    assert not part6.form_candidates(["It is critical for our expansion project."], d, families)
    assert not part6.form_candidates(["We need information.", "More information will follow."], d, families)


def test_verb_blanks(d):
    def one(s):
        return part6.verb_candidates([s], d)

    [b] = one("Please submit the form.")
    assert b["correct"] == "submit" and set(b["wrong"]) == {"submitting", "submits", "submitted"}
    [b] = one("The team will review the plan next week.")
    assert b["correct"] == "will review" and "reviewed" in b["wrong"]
    [b] = one("We will process it as soon as we hear from you.")   # "as soon as" is no future marker
    assert "processed" not in b["wrong"]
    [b] = one("All forms must be approved by Friday.")
    assert b["correct"] == "approved" and "approving" not in b["wrong"]
    assert not one("We pay once the invoice is corrected.")        # "is correct" also works


def test_a_failed_blank_is_replaced_or_the_set_is_dropped(d):
    def no_connector(item, q):
        if "Therefore" in q["choices"]:
            raise ValueError("blind check")

    item = _generate(d, no_connector)
    assert len(item["questions"]) == 4 and "Therefore" not in item["passage"]

    def nothing(item, q):
        raise ValueError("blind check")

    with pytest.raises(ValueError, match="not enough"):
        _generate(d, nothing)

    def late(item, q):
        raise ValueError("time limit")

    with pytest.raises(ValueError, match="time limit"):
        _generate(d, late)


def test_wrong_sentences_must_be_usable():
    rng = random.Random(1)

    def ask(wrong):
        return lambda cls, prompt: cls(wrong1=wrong, wrong2=WRONG[1], wrong3=WRONG[2])

    ok = part6.wrong_sentences(ask(WRONG[0]), EMAIL, 2, rng)
    assert ok["correct"] == EMAIL[2] and "無關" in ok["note"]
    assert part6.wrong_sentences(ask("The technicians need about four hours to finish the work on Monday."), EMAIL, 2, rng) is None
    assert part6.wrong_sentences(ask("The printers will not be replaced at all this year."), EMAIL, 2, rng) is None
