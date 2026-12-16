"""Part 5 topics (#31): what a question tests, which topic to write next, and the order questions reach the phone.

The phone picks practice for a weak skill by the pack title, so the title must be the narrow topic (連接詞, 所有格)
and use the same names as the short grammar lessons, not just 文法 / 詞性.
"""

from __future__ import annotations

import json
import re
import sqlite3
from collections import Counter
from dataclasses import dataclass

from learnlang.enrich import _POS_GROUP, _pos_group
from learnlang.generator import BLANK_STEM

PREPOSITIONS = set("""in on at by for with from to of about during until since within between among through
    despite without before after under over throughout against toward towards upon into beyond regarding
    concerning across along around behind beside besides near off onto past per via except unlike like""".split())
CONJUNCTIONS = {"although", "because", "unless", "while", "whereas", "if", "since", "once", "until", "before",
                "after", "so", "but", "or", "and", "yet", "though", "even though", "as soon as", "so that",
                "provided that", "whether", "as long as", "even if", "in case", "now that", "as",
                # prepositional look-alikes are the classic wrong options
                "despite", "in spite of", "because of", "due to", "owing to", "instead of", "regardless of"}
RELATIVES = {"who", "whom", "whose", "which", "that", "where", "when", "what", "whoever", "whatever", "why", "how"}
PRONOUNS = set("""he him his himself she her hers herself they them their theirs themselves it its itself we us
    our ours ourselves you your yours yourself yourselves i me my mine myself one oneself""".split())
POSSESSIVES = {"my", "your", "his", "her", "its", "our", "their"}

VOCAB = "詞彙"
GENERIC = ("文法", "詞性")   # the broad titles used before #31


@dataclass(frozen=True)
class Topic:
    share: float                 # about 4 vocabulary : 3 word form : 3 grammar in ten, close to the real test (#14)
    kind: str                    # what Part5Generator makes: vocab / form / grammar
    points: tuple[str, ...] = ()  # grammar points, or the part of speech the word-form answer should have


TOPICS = {
    VOCAB: Topic(40, "vocab"),
    "副詞": Topic(8, "form", ("adv",)),
    "形容詞": Topic(8, "form", ("a",)),
    "名詞": Topic(8, "form", ("n",)),
    "動詞": Topic(3, "form", ("v",)),
    "連接詞": Topic(6, "grammar", ("conjunction",)),
    "介系詞": Topic(4, "grammar", ("preposition",)),
    "時間介系詞": Topic(3, "grammar", ("time_preposition",)),
    "所有格": Topic(3, "grammar", ("possessive",)),
    "代名詞": Topic(2, "grammar", ("pronoun",)),
    "關係詞": Topic(3, "grammar", ("relative",)),
    "動詞時態": Topic(5, "grammar", ("tense", "agreement", "conditional")),
    "動詞原形": Topic(3, "grammar", ("base_form",)),
    "被動語態": Topic(3, "grammar", ("passive",)),
    "動名詞與不定詞": Topic(3, "grammar", ("gerund",)),
    "比較級": Topic(2, "grammar", ("comparative",)),
}

_VERB_SLOT = re.compile(r"\b(?:can|could|may|might|must|shall|should|will|would|do|does|did)(?: not)?$|"
                        r"\b(?:needs?|needed|wants?|wanted|plans?|planned|asked|required|able|essential|important|"
                        r"necessary|crucial|decided|agreed|helps?|try|tries|tried) to$")
_BE = r"(?:am|is|are|was|were|be|been|being)"
_TIME = re.compile(r"^\W*(?:the |a |an |this |next |last |each |every |end of |\d+(?:st|nd|rd|th)? |two |three |few )*"
                   r"(?:\d|noon|midnight|morning|afternoon|evening|night|day|week|month|quarter|year|hour|minute|"
                   r"summer|winter|spring|autumn|fall|end\b|(?:mon|tues|wednes|thurs|fri|satur|sun)day|"
                   r"january|february|march|april|may\b|june|july|august|september|october|november|december)")
_COMPARED = {"more", "most", "less", "least", "better", "best", "worse", "worst", "further", "furthest"}


def slot_group(stem: str) -> str | None:
    """The part of speech the blank clearly needs, from the words before it (only verbs are certain)."""
    left = stem.partition(BLANK_STEM)[0].lower().rstrip()
    return "v" if _VERB_SLOT.search(left) else None


def _verb_base(d, word: str) -> str | None:
    """The base form when the word is a verb or a verb inflection."""
    for w in (d.lemma_of(word), word):
        e = d.lookup(w).lemma if w else None
        if e and any(_POS_GROUP.get(s.pos) == "v" for s in e.senses):
            return e.word.lower()
    return None


def _verb_topic(d, stem: str, answer: str) -> str:
    left = stem.partition(BLANK_STEM)[0].lower().rstrip()
    words = answer.split()
    last = words[-1]
    base = _verb_base(d, last)
    participle = False
    if base and last != base:
        forms = d.lookup(base).lemma.forms
        participle = last in {w.strip() for w in forms.get("過去分詞", "").split(",")}
    if participle and (re.search(rf"\b{_BE}$", left) or any(re.fullmatch(_BE, w) for w in words[:-1])):
        return "被動語態"
    if len(words) == 1 and last == base and (slot_group(stem) or re.search(r"\b(?:to|please)$", left)):
        return "動詞原形"
    if words[0] == "to" or (len(words) == 1 and last.endswith("ing") and last != base
                            and not re.search(rf"\b{_BE}$", left)):
        return "動名詞與不定詞"
    return "動詞時態"


def _compares(choices: set[str], d) -> bool:
    if any(c.split()[0] in _COMPARED for c in choices):
        return True
    # high / higher / highest: an -er and an -est form of one word
    stems = [{c[:-n] for c in choices if c.endswith(end)} for end, n in (("er", 2), ("est", 3))]
    return bool(stems[0] & stems[1])


def classify(d, title: str, q: dict) -> str:
    """The topic of a question. title is its kind (詞彙 / 詞性 / 文法); a narrow title is kept."""
    if title not in GENERIC:
        return title
    choices = {o["text"].strip().lower() for o in q["options"]}
    answer = q["options"]["ABCD".index(q["answer"])]["text"].strip().lower()
    stem = q["stem"]
    if title == "詞性":
        if slot_group(stem) and _verb_base(d, answer) == answer:
            return "動詞原形"
        if _verb_base(d, answer) and _verb_topic(d, stem, answer) == "被動語態":
            return "被動語態"
        return {"adv": "副詞", "a": "形容詞", "n": "名詞"}.get(_pos_group(d, answer), "動詞")
    if choices <= PREPOSITIONS:
        after = stem.partition(BLANK_STEM)[2].lower()
        return "時間介系詞" if _TIME.search(after) else "介系詞"
    if choices <= CONJUNCTIONS:
        return "連接詞"
    if choices <= RELATIVES:
        return "關係詞"
    if choices <= PRONOUNS:
        after = re.match(r"\s+([a-z]+)", stem.partition(BLANK_STEM)[2].lower())
        # "her" and "his" are also an object and a pronoun: only before a noun or an adjective are they 所有格
        owns = after and _pos_group(d, d.lemma_of(after[1]) or after[1]) in ("n", "a", "v")
        return "所有格" if answer in POSSESSIVES and owns else "代名詞"
    if _compares(choices, d):
        return "比較級"
    return _verb_topic(d, stem, answer)


def relabel(conn: sqlite3.Connection, d) -> int:
    """Gives questions published under a broad title their narrow topic. Safe to run again."""
    rows = conn.execute(
        f"""SELECT p.id, p.title, q.stem, q.options_json, q.answer FROM packs p JOIN questions q ON q.pack_id = p.id
            WHERE p.genre = 'part5' AND p.title IN ({",".join("?" * len(GENERIC))}) ORDER BY q.version, q.id""",
        GENERIC).fetchall()
    titles = {r[0]: classify(d, r[1], {"stem": r[2], "options": json.loads(r[3]), "answer": r[4]}) for r in rows}
    with conn:
        conn.executemany("UPDATE packs SET title = ? WHERE id = ?", [(t, i) for i, t in titles.items()])
    return len(titles)


def weights(conn: sqlite3.Connection, profile_id: str) -> dict[str, float]:
    """Target share per topic, raised for topics the learner misses (first answers only, smoothed like the phone:
    unpractised counts as 1/6, so it changes little until there is evidence)."""
    seen: Counter = Counter()
    missed: Counter = Counter()
    for title, correct in conn.execute(
            """SELECT p.title, a.is_correct FROM attempts a JOIN questions q ON q.id = a.question_id
               JOIN packs p ON p.id = q.pack_id WHERE p.genre = 'part5' AND p.profile = ?
               AND a.id = (SELECT MIN(id) FROM attempts b WHERE b.question_id = a.question_id)""", (profile_id,)):
        seen[title] += 1
        missed[title] += not correct
    return {t: topic.share * (1 + (missed[t] + 1) / (seen[t] + 6)) for t, topic in TOPICS.items()}


def waiting(conn: sqlite3.Connection, profile_id: str) -> Counter:
    """Unanswered questions per topic."""
    return Counter(dict(conn.execute(
        """SELECT p.title, COUNT(*) FROM questions q JOIN packs p ON p.id = q.pack_id
           WHERE p.genre = 'part5' AND p.profile = ? AND q.status = 'active'
             AND p.status IN ('ready', 'delivered', 'acked')
             AND NOT EXISTS (SELECT 1 FROM attempts a WHERE a.question_id = q.id) GROUP BY p.title""",
        (profile_id,)).fetchall()))


def next_topic(have: Counter, tried: Counter, weight: dict[str, float], last: str | None = None) -> str:
    """The topic furthest below its share. Failed tries count too, so a topic the model cannot write
    does not use up the night; the same topic never comes twice in a row."""
    return min((t for t in weight if t != last), key=lambda t: (have[t] + tried[t]) / weight[t])


def mixed(rows: list, weight: dict[str, float]) -> list:
    """Rows (with title, oldest first) interleaved by share; the phone takes them from the front."""
    seen: Counter = Counter()
    ranked = []
    for i, r in enumerate(rows):
        seen[r["title"]] += 1
        ranked.append(((seen[r["title"]] - 0.5) / weight.get(r["title"], 3.0), i, r))
    return [r for _, _, r in sorted(ranked, key=lambda x: x[:2])]
