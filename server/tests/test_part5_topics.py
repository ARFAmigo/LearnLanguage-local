import json
import random
from collections import Counter

import pytest

from learnlang import db, part5_topics as topics, repo
from learnlang.dictionary import Dictionary
from learnlang.part5 import GRAMMAR_POINTS
from tests.conftest import DICT_PATH


@pytest.fixture(scope="module")
def d():
    if not DICT_PATH.exists():
        pytest.skip("需要先執行 scripts/import_ecdict.py 產生 dict_en.sqlite")
    return Dictionary(DICT_PATH)


def q(stem, answer, *wrong):
    return {"qtype": "form_cloze", "stem": stem, "answer": "A", "explanation_zh": "說明", "target": None,
            "options": [{"text": t, "error_type": "grammar", "reason_zh": "理由"}
                        for t in (answer, *wrong)]}


@pytest.mark.parametrize("title,stem,options,topic", [
    ("文法", "We stayed ____ the flight was late.", "because despite although unless", "連接詞"),
    ("文法", "The contract was signed ____ the manager.", "by with from of", "介系詞"),
    ("文法", "Please reply ____ the end of this month.", "by in on at", "時間介系詞"),
    ("文法", "The office opens ____ 9:30 sharp.", "at in on by", "時間介系詞"),
    ("文法", "Employees must wear ____ badges.", "their them theirs they", "所有格"),
    ("文法", "The staff will greet ____ warmly.", "her she hers herself", "代名詞"),
    ("文法", "She presented ____ report.", "her she hers herself", "所有格"),
    ("文法", "The clerk ____ helped us was kind.", "who whom whose which", "關係詞"),
    ("文法", "Visitors must ____ a badge.", "wear wears wore wearing", "動詞原形"),
    ("文法", "The form must be ____ by Friday.", "submitted submit submits submitting", "被動語態"),
    ("文法", "The contract ____ by both parties.", "was signed|signs|has signed|signing", "被動語態"),
    ("文法", "We look forward to ____ you.", "meeting meet met meets", "動名詞與不定詞"),
    ("文法", "She ____ the report last week.", "finished finishes finish finishing", "動詞時態"),
    ("文法", "This room is ____ than that one.", "larger large largest largely", "比較級"),
    ("詞性", "The team worked ____.", "carefully careful care careless", "副詞"),
    ("詞性", "We need more ____.", "information inform informative informed", "名詞"),
    ("詞性", "We will ____ you.", "inform information informative informed", "動詞原形"),
    ("詞彙", "We ____ it.", "approve reject print copy", "詞彙"),
    ("時間介系詞", "Open ____ May.", "in on at by", "時間介系詞"),
])
def test_classify(d, title, stem, options, topic):
    words = options.split("|") if "|" in options else options.split()
    assert topics.classify(d, title, q(stem, *words)) == topic


def test_every_topic_can_be_written():
    for name, t in topics.TOPICS.items():
        assert t.kind != "grammar" or set(t.points) <= set(GRAMMAR_POINTS), name
    used = {p for t in topics.TOPICS.values() if t.kind == "grammar" for p in t.points}
    assert used == set(GRAMMAR_POINTS)


def _add(conn, d, n, title, stem, *options):
    item = {"slug": f"p5-{n}", "genre": "part5", "scene": "辦公室", "title": title, "passage": "",
            "core_word": None, "review_words": [], "level": "B1", "questions": [q(stem, *options)]}
    with conn:
        repo.insert_pack(conn, d, "en-toeic", "en", item, source="llm", model="fake")


def test_relabel_gives_old_questions_a_narrow_topic(tmp_path, d):
    conn = db.connect(tmp_path / "app.sqlite")
    _add(conn, d, 1, "文法", "We stayed ____ the flight was late.", "because", "despite", "although", "unless")
    _add(conn, d, 2, "詞彙", "Please ____ the invoice.", "approve", "reject", "print", "copy")
    assert topics.relabel(conn, d) == 1 and topics.relabel(conn, d) == 0
    assert topics.waiting(conn, "en-toeic") == {"連接詞": 1, "詞彙": 1}


def test_next_topic_fills_the_scarce_ones():
    weight = {t: x.share for t, x in topics.TOPICS.items()}
    have, tried, last, made = Counter({"詞彙": 328, "連接詞": 14, "名詞": 18}), Counter(), None, []
    for _ in range(60):
        topic = topics.next_topic(have, tried, weight, last)
        assert topic != last
        tried[topic] += 1
        made.append(topic)
        last = topic
    assert "詞彙" not in made and {"所有格", "副詞", "被動語態"} <= set(made)
    # topics that only ever fail do not take the whole night
    assert max(Counter(made).values()) <= 15


def test_missed_topics_get_a_larger_share(tmp_path, d):
    conn = db.connect(tmp_path / "app.sqlite")
    _add(conn, d, 1, "連接詞", "We stayed ____ the flight was late.", "because", "despite", "although", "unless")
    before = topics.weights(conn, "en-toeic")
    qid = conn.execute("SELECT id FROM questions").fetchone()[0]
    cols = {r[1]: r for r in conn.execute("PRAGMA table_info(attempts)")}
    row = {"question_id": qid, "is_correct": 0}
    for name, r in cols.items():   # fill whatever else the table requires
        if r[3] and r[4] is None and not r[5] and name not in row:
            row[name] = 1 if r[2] == "INTEGER" else "2026-12-16T00:00:00Z"
    with conn:
        conn.execute("PRAGMA ignore_check_constraints = ON")
        conn.execute(f"INSERT INTO attempts ({','.join(row)}) VALUES ({','.join('?' * len(row))})", tuple(row.values()))
    after = topics.weights(conn, "en-toeic")
    assert after["連接詞"] > before["連接詞"] and after["副詞"] == before["副詞"]
    assert topics.waiting(conn, "en-toeic") == {}


def test_phone_gets_a_mix(client):
    from learnlang.config import get_settings
    conn = db.connect(get_settings().db_path)
    d = Dictionary(DICT_PATH)
    with conn:
        conn.execute("DELETE FROM packs WHERE genre = 'part5'")
    for n in range(12):
        _add(conn, d, n, "詞彙", f"Please ____ invoice number {n}.", "approve", "reject", "print", "copy")
    _add(conn, d, 99, "連接詞", "We stayed ____ the flight was late.", "because", "despite", "although", "unless")
    first = client.get("/packs?kind=part5&limit=5").json()
    assert len(first) == 5 and "連接詞" in [p["title"] for p in first]
    # fetching again before the ack returns the same questions
    assert {p["id"] for p in client.get("/packs?kind=part5&limit=5").json()} == {p["id"] for p in first}


class SentenceLLM:
    """Writes a sentence around whatever phrase it is given; answers every check correctly."""
    model = "fake"

    def ask(self, cls, system, prompt, *a, **k):
        import re
        phrase = re.search(r'contains exactly "([^"]+)"', prompt)[1]
        return cls(sentence=f"After the meeting in Taipei, the group there said {phrase} things near the old harbor today.")


@pytest.mark.parametrize("topic", ["副詞", "所有格", "動詞原形", "被動語態", "動名詞與不定詞", "比較級"])
def test_python_builds_the_scarce_topics(d, monkeypatch, topic):
    from learnlang.generator import Plan
    from learnlang.part5 import Part5Generator
    from learnlang.profiles import load_profile
    profile = load_profile("en-toeic")
    monkeypatch.setattr("learnlang.part5.translate", lambda *a: "中文")
    for seed in range(40):
        g = Part5Generator(SentenceLLM(), d, profile, random.Random(seed))
        monkeypatch.setattr(g, "_blind_ok", lambda q, c: True)
        item = g.make(topic, [Plan(core="invoice", genre="part5", scene=profile.scenes[0], review=[], level="B1", seed=seed)])
        q_ = item["questions"][0]
        texts = [o["text"] for o in q_["options"]]
        answer = texts["ABCD".index(q_["answer"])]
        assert item["title"] == topic, (q_["stem"], answer)
        assert len(set(texts)) == 4 and q_["stem"].count("____") == 1 and answer.lower() in q_["explanation_zh"]
