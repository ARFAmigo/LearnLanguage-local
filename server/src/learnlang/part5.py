"""TOEIC Part 5: standalone single-sentence questions (no passage).

Kinds (rotated so a set feels like the real test):
  form     word form of a core word; the four options are its dictionary inflections
  vocab    four words of the same part of speech; only the core word fits the meaning
  grammar  preposition / conjunction / relative pronoun / pronoun / verb tense; options come from closed sets
Every item passes cheap rule checks and the order-swapped blind solve shared with the pack generator.

Storage: each item is a pack with genre "part5", an empty passage and one question, so delivery, acks,
grading, review scheduling and de-duplication all reuse the pack machinery.
"""

from __future__ import annotations

import logging
import json
import re
import uuid
from datetime import date
from typing import Literal

from pydantic import BaseModel, Field

from learnlang.enrich import _POS_GROUP, _pos_group, _zh_chars
from learnlang.generator import (BLANK_STEM, PASSAGE_SYSTEM as SYSTEM_EN, SYSTEM, FormQOut, Generator, PackRejected,
                                 Plan, _CJK_RE, _explanation_ok, _norm_blank, _shuffle, _wrong as _form_wrong, zh)
from learnlang import part5_checks
from learnlang.part5_topics import (CONJUNCTIONS, PREPOSITIONS, PRONOUNS, RELATIVES, TOPICS, VOCAB, classify,
                                    slot_group)
from learnlang.profiles import PROFILES_DIR
from learnlang.levels import shift
from learnlang.ollama import OllamaError

log = logging.getLogger(__name__)

GENRE = "part5"
KIND_LABELS = {"form": "詞性", "vocab": VOCAB, "grammar": "文法"}

GRAMMAR_POINTS = {
    "preposition": ("a preposition (e.g. in / on / by / during / within / despite)", PREPOSITIONS),
    "conjunction": ("a conjunction or a look-alike preposition (e.g. although / because / unless / despite / "
                    "because of)", CONJUNCTIONS),
    "time_preposition": ("a preposition before a time expression (e.g. at noon / on Monday / in May / by Friday / "
                         "within three days)", PREPOSITIONS),
    "relative": ("a relative pronoun (who / whom / whose / which / that / where)", RELATIVES),
    "pronoun": ("a personal pronoun in the right case (e.g. he / him / his / himself)", PRONOUNS),
    "possessive": ("a possessive determiner right before a noun (e.g. Employees must wear ____ badges: their / them / "
                   "theirs / themselves)", PRONOUNS),
    "base_form": ("the base form of a verb right after a modal such as must, can, should or will (e.g. Visitors must "
                  "____ a badge: wear / wears / wore / wearing)", None),
    "tense": ("the right verb tense or form of one common verb (e.g. completed / has completed / will complete / "
              "completing)", None),
    "agreement": ("subject-verb agreement: the verb form that matches a subject separated from it by a phrase "
                  "(e.g. The list of applicants ____ reviewed: is / are / being / have been)", None),
    "gerund": ("a gerund or an infinitive after a verb, adjective or preposition (e.g. look forward to ____: "
               "meeting / meet / met / be meeting)", None),
    "passive": ("active or passive voice of one verb (e.g. The contract ____ by both parties: was signed / "
                "signed / has signed / signing)", None),
    "comparative": ("a comparative or superlative form of one adjective or adverb (e.g. higher / highest / "
                    "high / more highly)", None),
    "conditional": ("the verb form in a conditional sentence, including an inverted one (e.g. Should you ____ "
                    "any questions / Had we ____ earlier)", None),
}
# verb-form points fill `verb` with the base word (an adjective for comparative)
_FORM_POINTS = {"base_form", "tense", "agreement", "gerund", "passive", "comparative", "conditional"}

# real Part 5 sentences are one longer business sentence, often with a clause or phrase (#14)
LENGTH_RULE = (" The sentence must be 14 to 25 words long and read like a real business sentence, usually with a "
               "clause or a phrase (for example 'Due to ..., ...', '..., which ...', 'Before ..., ...').")
MIN_WORDS = 12


def word_count(stem: str) -> int:
    return len(stem.replace(BLANK_STEM, " x ").split())

_SIMILAR = (
    {"about", "regarding", "concerning"}, {"toward", "towards"},
    {"although", "though", "even though"}, {"despite", "in spite of"},
    {"because of", "due to", "owing to"}, {"provided that", "as long as"},
)


# ── TOEIC word list ─────────────────────────────────────────────────────────

def load_families(profile_id: str = "en-toeic") -> list[list[str]]:
    """Word families from profiles/<id>-words.txt (one family per line, core first). Missing file → []."""
    path = PROFILES_DIR / f"{profile_id}-words.txt"
    if not path.exists():
        return []
    out: list[list[str]] = []
    for line in path.read_text(encoding="utf-8").splitlines():
        words = [w.lower() for w in line.split("#")[0].split()]
        if words:
            out.append(list(dict.fromkeys(words)))
    return out


def family_of(word: str, families: list[list[str]]) -> list[str]:
    w = word.lower()
    return next((f for f in families if w in f), [w])


def pick_cores(families: list[list[str]], n: int, used: set[str], rng, prefer: list[str] = ()) -> list[str]:
    """Core words for Part 5: list words the learner looked up first, then the rest of the list at random;
    a family is skipped when any member has been a core already."""
    listed = {w for f in families for w in f}
    pool = [w for w in prefer if w.lower() in listed]
    rest = [f[0] for f in families]
    rng.shuffle(rest)
    rest.sort(key=lambda w: len(family_of(w, families)) < 4)   # bigger families first: they can be word-form
    picked: list[str] = []
    taken = {u.lower() for u in used}
    for w in pool + rest:
        fam = family_of(w, families)
        if taken & set(fam):
            continue
        picked.append(w)
        taken |= set(fam)
        if len(picked) == n:
            return picked
    if used and len(picked) < n:   # the whole list has been used: start again, still one family per batch
        again = pick_cores(families, n - len(picked), set(), rng, prefer)
        picked += [w for w in again if not set(family_of(w, families)) & {x for p in picked for x in family_of(p, families)}]
    return picked[:n]


def _common(a: str, b: str) -> int:
    n = 0
    while n < min(len(a), len(b)) and a[n] == b[n]:
        n += 1
    return n


def leaks(stem: str, answer: str, family: list[str]) -> bool:
    """The sentence (outside the blank) already contains the answer, a word of its family or a close relative
    (authentic / authenticity, absent / absence) — but not just a similar start (approve / approximately)."""
    words = set(re.findall(r"[a-z]+", stem.replace(BLANK_STEM, " ").lower()))
    targets = set(family) | {answer.lower()}
    return any(w in targets or _common(w, t) >= max(5, min(len(w), len(t)) - 1)
               for w in words for t in targets)


def echoes(stem: str, answer: str) -> bool:
    """The answer repeats the word right before or after the blank ("use it ____" → it)."""
    before, _, after = stem.partition(BLANK_STEM)
    near = re.findall(r"[a-z']+", before.lower())[-1:] + re.findall(r"[a-z']+", after.lower())[:1]
    return answer.lower() in near


_DETERMINERS = {"a", "an", "the", "my", "your", "his", "her", "its", "our", "their", "this", "that", "these",
                "those", "some", "any", "each", "every"}
_PRONOUNS = _DETERMINERS | {"i", "me", "you", "he", "him", "she", "it", "we", "us", "they", "them", "mine", "yours",
                            "hers", "ours", "theirs", "himself", "herself", "itself", "themselves", "ourselves"}


def double_determiner(stem: str, answer: str) -> bool:
    """A determiner or pronoun answer right after another determiner ("the ____ equipment" → their)."""
    before = re.findall(r"[a-z']+", stem.partition(BLANK_STEM)[0].lower())[-1:]
    return answer.lower() in _PRONOUNS and bool(before) and before[0] in _DETERMINERS


def _groups(d, word: str) -> set[str]:
    e = d.lookup(word).lemma
    return {_POS_GROUP[s.pos] for s in e.senses if s.pos in _POS_GROUP} if e else set()


def _fits_slot(stem: str, group: str, correct: str, core: str) -> bool:
    # Conservative cues only. "to" also occurs as a preposition (look forward to).
    left = stem.partition(BLANK_STEM)[0].lower().rstrip()
    if re.search(r"\b(?:can|could|may|might|must|shall|should|will|would|do|does|did)"
                 r"(?: not)?$|\b(?:needs?|needed|wants?|wanted|plans?|planned|asked|required|able) to$", left):
        return group == "v" and correct.lower() == core.lower()
    if re.search(r"\b(?:a|an|the)$", left):
        return group in {"n", "a"}
    return True


def _reason_matches(reason: str, word: str, choices: set[str]) -> bool:
    mentioned = set(re.findall(r"[a-z]+", reason.lower())) & choices
    return bool(_CJK_RE.search(reason)) and word.lower() in mentioned


_REASON = "繁體中文（台灣）：為什麼這個選項錯，一句話。"


class VocabStemOut(BaseModel):
    stem: str = Field(description="One new English business sentence with exactly one blank written as ____")
    correct: str = Field(description="The target word, in the form the sentence needs, that fills the blank.")
    alt_1: str = Field(description="A single English word, same part of speech, that looks plausible in a business "
                                   "sentence but gives the wrong meaning in this blank.")
    alt_2: str = Field(description="Another such single English word.")
    alt_3: str = Field(description="Another such single English word.")
    alt_4: str = Field(description="Another such single English word.")
    alt_5: str = Field(description="Another such single English word.")


class VocabExplainOut(BaseModel):
    explanation_zh: str = Field(description="繁體中文（台灣）：句子的意思、為什麼只有正解的意思通順，2-3 句。")
    reason_1_zh: str = Field(description="繁體中文：錯誤選項 1 為什麼不對（它的意思放進句子哪裡不通）。")
    reason_2_zh: str = Field(description="繁體中文：錯誤選項 2 為什麼不對。")
    reason_3_zh: str = Field(description="繁體中文：錯誤選項 3 為什麼不對。")


class GrammarOut(BaseModel):
    stem: str = Field(description="One new English business sentence with exactly one blank written as ____")
    verb: str = Field(description="For a verb tense question: the base form of the verb used. Otherwise empty.")
    correct: str = Field(description="The only grammatically correct option.")
    explanation_zh: str = Field(description="繁體中文（台灣）：考的文法重點、句子裡的線索、為什麼正解正確，2-3 句。")
    d1_text: str = Field(description="Wrong English option 1.")
    d1_reason_zh: str = Field(description=_REASON)
    d2_text: str = Field(description="Wrong English option 2.")
    d2_reason_zh: str = Field(description=_REASON)
    d3_text: str = Field(description="Wrong English option 3.")
    d3_reason_zh: str = Field(description=_REASON)


class SentenceOut(BaseModel):
    sentence: str = Field(description="One complete, natural English business sentence without any blank")


# ── topics built in Python (#31): the model only writes a plain sentence around a given phrase ──────────────

# everyday business verbs that take an object, so active and passive both sound natural
VERBS = """submit review approve confirm deliver complete prepare install inspect update announce schedule sign
    replace repair organize cancel postpone collect distribute hire promote launch ship process purchase test
    discuss print reserve""".split()
GERUND_CUES = ("look forward to", "is responsible for", "is interested in", "is considering", "should avoid",
               "has finished", "recommends", "is in charge of", "is committed to")
INFINITIVE_CUES = ("has decided", "is planning", "has agreed", "would like", "hopes")
# answer: what stands before a noun, the wrong forms of the same pronoun
OWNERS = {"their": ("them", "theirs", "they"), "our": ("us", "ours", "we"), "your": ("you", "yours", "yourself"),
          "his": ("him", "he", "himself"), "her": ("hers", "she", "herself")}
# answer first, then other words of its family that cannot stand in an adverb's place
ADVERBS = [w.split() for w in """carefully careful care|quickly quick quickness|clearly clear clarity|
    accurately accurate accuracy|regularly regular regularity|promptly prompt promptness|
    successfully successful success|efficiently efficient efficiency|significantly significant significance|
    directly direct direction|temporarily temporary temporariness|frequently frequent frequency|
    securely secure security|thoroughly thorough thoroughness|properly proper properness|
    professionally professional profession|safely safe safety|politely polite politeness|
    consistently consistent consistency|gradually gradual gradualness""".replace("\n", "").split("|")]
# comparative, base, superlative, adverb
COMPARATIVES = [w.split() for w in """higher high highest highly|lower low lowest lowly|cheaper cheap cheapest cheaply|
    faster fast fastest fastness|larger large largest largely|longer long longest length|
    quieter quiet quietest quietly|newer new newest newly|safer safe safest safely|
    wider wide widest widely""".replace("\n", "").split("|")]
OWNER_HINT = {"their": "It is about the employees.", "our": "The writer speaks for the company.",
              "your": "It speaks to a customer.", "his": "Mr. Lin is the subject and does something.",
              "her": "Ms. Lin is the subject and does something."}


def _wrong(out: BaseModel, error_type: str) -> list[tuple[str, str, str]]:
    return [(getattr(out, f"d{i}_text"), error_type, getattr(out, f"d{i}_reason_zh")) for i in (1, 2, 3)]


class Part5Generator(Generator):
    """Reuses the pack generator's model calls, retries and blind solving; adds no passage."""

    def __init__(self, *args, families: list[list[str]] | None = None, **kwargs):
        super().__init__(*args, **kwargs)
        self.families = load_families(self.profile.id) if families is None else families

    def make(self, topic: str, plans: list[Plan]) -> dict:
        """One question on a topic; takes a core word from plans (a suitable one for the kind) and uses it up."""
        t = TOPICS[topic]
        point = self.rng.choice(t.points) if t.points else ""
        i = len(plans) - 1   # grammar needs no core word: leave the best words at the front for the others
        if t.kind != "grammar":
            # word-form questions need a family, so vocabulary prefers words without one
            i = next((n for n, p in enumerate(plans) if bool(self.family_options(p.core)) == (t.kind == "form")), 0)
        return self.generate_item(plans.pop(i), t.kind, point)

    def _built_spec(self, plan: Plan, point: str) -> tuple[str, str, str | tuple[str, str], list[str], str] | None:
        """(phrase the sentence must contain, instruction, answer, wrong options, Chinese reason) or None."""
        if point == "adv":
            answer, adjective, noun = self.rng.choice(ADVERBS)
            return (answer, f'The adverb "{answer}" describes how or how much something is done.', answer,
                    [adjective, noun, f"more {adjective}"], f"空格修飾動作，需要副詞 {answer}")
        if point == "comparative":
            answer, *wrong = self.rng.choice(COMPARATIVES)
            return (f"is {answer} than", "It compares two things.", (answer, " than"), wrong, f"後面有 than，要用比較級 {answer}")
        if point == "possessive":
            answer = self.rng.choice(list(OWNERS))
            noun = self.rng.choice(("report", "schedule", "proposal", "presentation", "order", "account", "suggestions"))
            return (f"{answer} {noun}", OWNER_HINT[answer], (answer, f" {noun}"),
                    list(OWNERS[answer]), f"空格後面有名詞 {noun}，前面要用所有格 {answer}")
        if point not in ("base_form", "passive", "gerund"):
            return None
        verb = self.rng.choice(VERBS)
        f = {k: v.split(",")[0].strip() for k, v in self.d.lookup(verb).lemma.forms.items()}
        past, ing, third = f["過去分詞"], f["現在分詞"], f["第三人稱單數"]
        if point == "base_form":
            modal = self.rng.choice(("must", "should", "can", "will"))
            return (f"{modal} {verb}", "", verb, [third, past, ing], f"助動詞 {modal} 後面接原形動詞 {verb}")
        if point == "passive":
            be = self.rng.choice(("will be", "must be", "has been", "was", "were"))
            return (f"{be} {past}", "It is in the passive voice and says when, where or by whom.", past,
                    [verb, third, f"having {past}"], f"主詞是接受動作的一方，{be} 後面接過去分詞 {past} 表示被動")
        if self.rng.random() < 0.65:
            cue = self.rng.choice(GERUND_CUES)
            return (f"{cue} {ing}", "", ing, [verb, third, f"to {verb}"], f"{cue} 後面接動名詞 {ing}")
        cue = self.rng.choice(INFINITIVE_CUES)
        return (f"{cue} to {verb}", "", f"to {verb}", [ing, third, past], f"{cue} 後面接不定詞 to {verb}")

    def _built_question(self, plan: Plan, point: str) -> dict | None:
        """A question whose blank, options and explanation come from Python; None when the point needs the model."""
        for attempt in range(3):
            spec = self._built_spec(plan, point)
            if spec is None:
                return None
            phrase, extra, answer, wrong, reason = spec
            try:
                out = self.llm.ask(SentenceOut, SYSTEM_EN,
                                   f'Write one natural English business sentence that contains exactly "{phrase}". '
                                   f"{extra} Setting: {plan.scene.en}. " "It must be 14 to 25 words long, with one main idea. "
                                   "No blank, no quotation marks.",
                                   temperature=0.6, seed=plan.seed + 211 + attempt * 101)
            except OllamaError:
                continue
            text = out.sentence.strip()
            found = list(re.finditer(rf"\b{re.escape(phrase)}\b", text, re.I))
            if len(found) != 1 or _CJK_RE.search(text):
                continue
            end = found[0].end()
            if isinstance(answer, tuple):   # the answer is followed by the rest of the phrase (higher | than)
                answer, rest = answer
                end -= len(rest)
            at = end - len(answer)
            stem = text[:at] + BLANK_STEM + text[end:]
            if text[at].isupper():   # the blank opens the sentence (Their report ...)
                answer, *wrong = [w[0].upper() + w[1:] for w in (answer, *wrong)]
            others = set(re.findall(r"[a-z]+", stem.lower()))
            if point != "possessive" and (answer.lower() in others or leaks(stem, answer, [w for w in wrong if " " not in w] + [answer])):
                continue
            options, key = _shuffle(answer, [(w, "grammar", f"{w} 的形式不對：{reason}。") for w in wrong], self.rng)
            q = {"qtype": "form_cloze", "stem": stem, "options": options, "answer": key,
                 "explanation_zh": f"{reason}。", "target": None}
            if self._blind_ok(q, None):
                return q
        raise PackRejected(f"{point} sentence failed 3 times")

    def generate_item(self, plan: Plan, kind: str, grammar_point: str = "preposition") -> dict:
        self._deadline = float("inf")
        built = self._built_question(plan, grammar_point) if kind != "vocab" else None
        options = self.family_options(plan.core) if kind == "form" else None
        if kind == "form" and options is None and not built:
            kind = "vocab"
        if built:
            q, core = built, None
        elif kind == "form":
            q = self._family_question(plan, options, grammar_point)
            core = plan.core
        elif kind == "vocab":
            q = self._vocab_question(plan)
            core = plan.core
        else:
            q = self._grammar_question(plan, grammar_point)
            core = None
        answer = q["options"]["ABCD".index(q["answer"])]["text"] if "options" in q else ""
        if answer and echoes(q["stem"], answer):
            raise PackRejected(f"answer {answer!r} repeats the word next to the blank")
        if answer and double_determiner(q["stem"], answer):
            raise PackRejected(f"answer {answer!r} follows another determiner")
        if "options" in q:
            q["stem_zh"] = translate(self.llm, full_sentence(q))
        title = classify(self.d, KIND_LABELS[kind], q) if "options" in q else KIND_LABELS[kind]
        return {
            "slug": f"p5-{date.today():%Y%m%d}-{uuid.uuid4().hex[:8]}",
            "genre": GENRE, "scene": plan.scene.zh, "title": title, "passage": "",
            "core_word": core, "review_words": [], "level": plan.level, "questions": [q],
        }

    def _blind_ok(self, q: dict, context: str | None) -> bool:
        if word_count(q["stem"]) < MIN_WORDS:
            log.info("too short for Part 5 (%d words): %s", word_count(q["stem"]), q["stem"])
            return False
        # Catch a second sentence without splitting common titles or initials.
        stem = re.sub(r"\b(?:Mr|Mrs|Ms|Dr|[A-Z])\.", "", q["stem"])
        if re.search(r"[.!?]\s+[A-Z]", stem):
            return False
        if re.search(r"[*#]|_zh|_{5,}", stem):
            return False
        answer = q["options"]["ABCD".index(q["answer"])]["text"]
        reason = part5_checks.problem(self.d, q["stem"], answer)   # rules first: they cost nothing (#34)
        if reason:
            log.info("answer %r rejected (%s): %s", answer, reason, q["stem"])
            return False
        # In a clear base-form slot, do not let the model teach an incorrect tense rule.
        left = stem.partition(BLANK_STEM)[0].lower().rstrip()
        if re.search(r"\b(?:will|can|could|should|might|must|would|decided to|needs? to)$", left):
            options = q["options"]
            correct = options["ABCD".index(q["answer"])]["text"].lower()
            # ECDICT may list a noun before the verb (e.g. implement).
            entry = self.d.lookup(correct).lemma if correct.isalpha() else None
            if entry and any(_POS_GROUP.get(s.pos) == "v" for s in entry.senses):
                if (self.d.lemma_of(correct) or correct).lower() != correct:
                    return False
                forms = {w.lower() for w in self._forms(correct)}
                if not all(o["text"].lower() in forms for o in options):
                    if re.search(r"過去式|過去分詞|現在分詞", q.get("explanation_zh", "")):
                        return False
                else:
                    reason = ("情態助動詞後接原形動詞" if not left.endswith(" to")
                              else "這裡的 to 表示不定詞，後面接原形動詞")
                    q["explanation_zh"] = f"{reason}，因此填入 {correct}。"
                    for opt in options:
                        if opt["text"].lower() != correct:
                            opt["reason_zh"] = f"{opt['text']} 並非原形，這裡需要 {correct}。"
        return (super()._blind_ok(q, context) and part5_checks.reads_right(self.llm, q["stem"], answer)
                and self.single_answer(q))

    def single_answer(self, q: dict) -> bool:
        """Asks the model to try every option in the blank; another option that also works means two answers."""
        return single_answer(self.llm, q)

    # ── word form (word family) ─────────────────────────────────────────────

    def family_options(self, core: str) -> list[str] | None:
        """Four members of the core's family, at least three parts of speech (success / succeed / successful /
        successfully); a verb inflection fills the fourth slot when the family is short. None if not possible."""
        family = [w for w in family_of(core, self.families) if self.d.lookup(w).lemma is not None]
        groups: dict[str, str] = {}
        for w in family:
            g = _pos_group(self.d, w)
            if g and g not in groups.values():
                groups[w] = g
        if len(groups) < 3:
            return None
        options = list(groups)[:4]
        if len(options) < 4:
            verb = next((w for w, g in groups.items() if g == "v"), None)
            extra = [f for f in (self._forms(verb) if verb else []) if f.lower() not in options and f.isalpha()]
            extra = [f for f in extra if f.lower().endswith(("ed", "ing"))]
            if not extra:
                return None
            options.append(extra[0].lower())
        return options

    def _family_question(self, plan: Plan, options: list[str], group: str = "") -> dict:
        listed = ", ".join(options)
        want = next((w for w in options if _pos_group(self.d, w) == group), None)
        prompt = (
            f'Write one TOEIC Part 5 word-form question. The four options are exactly: {listed} '
            "(the same word family, different parts of speech).\n"
            "Write a new business sentence with one blank ____ where grammar allows exactly ONE of them: the words "
            "around the blank decide the part of speech (an article or adjective before a noun, an adverb before a "
            "verb or adjective, an adjective after be). Good: 'The new system has ____ reduced our costs.' "
            "(adverb → significantly). Bad: 'We need ____ of the plan.' (two could fit).\n"
            + (f'The correct answer must be "{want}".\n' if want else "") +
            "Do not use any of the four words, or another word from their family, anywhere else in the sentence.\n"
            'Put the right one in correct and the other three in d1_text, d2_text, d3_text, all with error_type '
            '"form", each with a reason.\n'
            f"Setting of the sentence: {plan.scene.en}." + LENGTH_RULE
        )
        family = family_of(plan.core, self.families)

        def build(out: FormQOut) -> dict | None:
            out.stem = _norm_blank(out.stem)
            correct = out.correct.strip()
            if out.stem.count(BLANK_STEM) != 1 or not _explanation_ok(out.explanation_zh):
                return None
            given = {correct.lower()} | {getattr(out, f"d{i}_text").strip().lower() for i in (1, 2, 3)}
            if given != set(options) or any(getattr(out, f"d{i}_error_type") != "form" for i in (1, 2, 3)):
                log.info("family options differ: %s", sorted(given))
                return None
            if leaks(out.stem, correct, family + options):
                log.info("family stem leaks the answer: %s", out.stem)
                return None
            opts, answer = _shuffle(correct, _form_wrong(out, True), self.rng)
            return {"qtype": "form_cloze", "stem": out.stem.strip(), "options": opts, "answer": answer,
                    "explanation_zh": zh(out.explanation_zh), "target": self._form_target(plan.core, out)}

        return self._with_retry(FormQOut, prompt, plan.seed + 7, build, context=None)

    # ── vocabulary ──────────────────────────────────────────────────────────

    def _vocab_question(self, plan: Plan) -> dict:
        """The model writes the sentence; the dictionary supplies wrong options of the same part of speech,
        level and form whose meanings do not overlap with the answer; the model then explains them."""
        core = plan.core
        group = _pos_group(self.d, core)
        if group is None:
            raise PackRejected(f"{core}: unknown part of speech")
        prompt = (
            f'Write one TOEIC Part 5 vocabulary question. The answer is "{core}" ({self._senses_text(core)}); '
            "use the form the sentence needs.\n"
            f"Write a new business sentence (setting: {plan.scene.en}) with one blank ____ where the meaning "
            "clearly calls for this word. Fields: stem = the sentence with ____, correct = the word as it fills "
            "the blank, alt_1..alt_5 = plausible-looking wrong words (not synonyms)." + LENGTH_RULE
        )
        for attempt in range(3):
            self._check_time()
            try:
                out = self.llm.ask(VocabStemOut, SYSTEM_EN, prompt, temperature=0.6, seed=plan.seed + 41 + attempt * 101)
            except OllamaError:
                continue
            stem, correct = _norm_blank(out.stem).strip(), out.correct.strip()
            if stem.count(BLANK_STEM) != 1 or _CJK_RE.search(stem + correct):
                continue
            if correct.lower() != core.lower() and (self.d.lemma_of(correct) or "").lower() != core.lower():
                log.info("vocab answer %r is not %s", correct, core)
                continue
            if not _fits_slot(stem, group, correct, core):
                continue
            if leaks(stem, correct, family_of(core, self.families)):
                log.info("vocab stem leaks the answer: %s", stem)
                continue
            proposed = [getattr(out, f"alt_{i}").strip() for i in range(1, 6)]
            # the sense used here decides the distractors' part of speech (to ____ → a verb, even for coordinate)
            used = slot_group(stem)
            wrong = self._vocab_distractors(core, correct, used if used in _groups(self.d, core) else group,
                                            plan.level, proposed)
            if len(wrong) < 3:
                raise PackRejected(f"{core}: not enough distractors")
            listed = "\n".join(f"{n}. {w}" for n, w in enumerate(wrong, 1))
            try:
                ex = self.llm.ask(VocabExplainOut, SYSTEM,
                                  f"Sentence: {stem}\nCorrect answer: {correct}\nWrong options:\n{listed}\n"
                                  "Explain in Traditional Chinese. Include the matching English word in each reason.",
                                  temperature=0.3, seed=plan.seed + attempt)
            except OllamaError:
                continue
            if not _explanation_ok(ex.explanation_zh):
                continue
            reasons = [ex.reason_1_zh, ex.reason_2_zh, ex.reason_3_zh]
            choices = {w.lower() for w in [correct, *wrong]}
            if any(not _reason_matches(r, w, choices) for w, r in zip(wrong, reasons)):
                continue
            options, answer = _shuffle(correct, [(w, "nuance", r) for w, r in zip(wrong, reasons)], self.rng)
            q = {"qtype": "form_cloze", "stem": stem, "options": options, "answer": answer,
                 "explanation_zh": zh(ex.explanation_zh),
                 "target": {"lemma": core, "kind": "sense", "sense_idx": 0, "review": {"cloze": stem, "answer": correct}}}
            if self._blind_ok(q, None):
                return q
        raise PackRejected("vocab failed 3 times")

    def _vocab_distractors(self, core: str, correct: str, group: str, level: str,
                           proposed: list[str] | None = None) -> list[str]:
        """Model-proposed look-alikes first (plausible), dictionary words as a fallback; every option must be a
        real word of the same part of speech whose dictionary meaning does not overlap with the answer."""
        core_entry = self.d.lookup(core).lemma
        label = next((k for k, v in core_entry.forms.items() if v.lower() == correct.lower()), None) \
            if correct.lower() != core.lower() else None
        levels = (level, shift(level, -1), shift(level, 1))
        rows = self.d.conn.execute(
            f"""SELECT word FROM entries WHERE level IN (?, ?, ?) AND lemma IS NULL AND frq > 0
                  AND length(word) >= 4 AND word NOT GLOB '*[^a-z]*' AND word_lc != ?
                ORDER BY random() LIMIT 200""", (*levels, core.lower())).fetchall()
        core_zh = _zh_chars(self.d, core)
        # other TOEIC list words (business vocabulary) before random dictionary words; never the core's family
        family = set(family_of(core, self.families))
        listed = [w for f in self.families if not family & set(f) for w in f]
        self.rng.shuffle(listed)
        rows = [(w,) for w in listed] + rows
        out: list[str] = []
        # at most one model-proposed look-alike (challenge) — more of them too often make a second right answer
        plausible = [w for w in (proposed or []) if re.fullmatch(r"[A-Za-z]+", w)] if not self.families else []
        candidates = plausible + [r[0] for r in rows]
        used_plausible = 0
        for w in candidates:
            from_model = w in plausible
            if from_model and used_plausible >= 1:
                continue
            if self.d.lookup(w).lemma is None:
                continue
            base = self.d.lookup(w).lemma.word
            if base.lower() == core.lower():
                continue
            w = base
            if _pos_group(self.d, w) != group or (_zh_chars(self.d, w) & core_zh):
                continue
            if label:  # same form as the answer (approved → rejected, not reject)
                e = self.d.lookup(w).lemma
                w = (e.forms.get(label) or "").split(",")[0].strip() if e else ""
                if not w:
                    continue
            if w.lower() not in {o.lower() for o in out}:
                out.append(w)
                used_plausible += from_model
            if len(out) == 3:
                break
        return out

    # ── grammar ─────────────────────────────────────────────────────────────

    def _grammar_question(self, plan: Plan, point: str) -> dict:
        desc, allowed = GRAMMAR_POINTS[point]
        prompt = (
            f"Write one TOEIC Part 5 grammar question that tests {desc}.\n"
            f"Write a new business sentence (setting: {plan.scene.en}) with one blank ____. Exactly one option "
            "is grammatically correct; the three wrong options are the same kind of word (or other forms of the "
            "same verb) and are clearly wrong in standard English."
            + LENGTH_RULE
            + (" Fill in the field verb with the base word (the verb, or the adjective/adverb for a comparison)."
               if point in _FORM_POINTS else
               " Leave verb empty. All four options (the answer and the three wrong ones) must be taken from this "
               "list: " + ", ".join(sorted(allowed)) + ".")
        )

        def build(out: GrammarOut) -> dict | None:
            out.stem = _norm_blank(out.stem)
            if out.stem.count(BLANK_STEM) != 1 or not _explanation_ok(out.explanation_zh):
                return None
            texts = [out.correct.strip()] + [t.strip() for t, _, _ in _wrong(out, "grammar")]
            if any(not t or _CJK_RE.search(t) for t in texts):
                return None
            choices = {t.lower() for t in texts}
            if len(choices) != 4 or any(len(choices & group) > 1 for group in _SIMILAR):
                return None
            if allowed is not None:
                bad = [t for t in texts if t.lower() not in allowed]
                if bad:
                    log.info("%s options outside the closed set: %s", point, bad)
                    return None
            else:
                verb = out.verb.strip().lower()
                if not verb or self.d.lookup(verb).lemma is None:
                    return None
                def has_verb(t: str) -> bool:
                    words = re.findall(r"[A-Za-z]+", t)
                    if point == "comparative":   # higher / more efficiently: the base word inside the option
                        return any(verb[:max(3, len(verb) - 2)] in w.lower() for w in words) or t.lower() in {
                            "better", "best", "worse", "worst", "more", "most", "less", "least"}
                    return any(w.lower() == verb or (self.d.lemma_of(w) or "").lower() == verb for w in words)
                if not all(has_verb(t) for t in texts):
                    log.info("tense options are not forms of %s: %s", verb, texts)
                    return None
            options, answer = _shuffle(out.correct, _wrong(out, "grammar"), self.rng)
            return {"qtype": "form_cloze", "stem": out.stem.strip(), "options": options, "answer": answer,
                    "explanation_zh": zh(out.explanation_zh), "target": None}

        return self._with_retry(GrammarOut, prompt, plan.seed + 53, build, context=None)

    def _senses_text(self, word: str) -> str:
        e = self.d.lookup(word).lemma
        if not e:
            return word
        return "; ".join(f"{s.pos or ''} {'、'.join(s.meanings[:3])}".strip() for s in e.senses[:2])


# ── stricter automatic review (#14) ─────────────────────────────────────────

FIT_SYSTEM = ("You are a strict TOEIC test editor checking that a question has only one correct answer. "
              "Reply with JSON only.")


class FitOut(BaseModel):
    check_a: str = Field(max_length=200, description="Sentence with option A in the blank: works or not, and why")
    check_b: str = Field(max_length=200, description="Same for option B")
    check_c: str = Field(max_length=200, description="Same for option C")
    check_d: str = Field(max_length=200, description="Same for option D")
    fits: list[Literal["A", "B", "C", "D"]] = Field(
        description="Every letter whose sentence is grammatical AND makes sense in business English")


def single_answer(llm, q: dict) -> bool:
    """True when the model finds no option besides the answer that also works in the blank."""
    listed = "\n".join(f"{'ABCD'[i]}. {o['text']}" for i, o in enumerate(q["options"]))
    prompt = (f"Sentence: {q['stem']}\nOptions:\n{listed}\n"
              "Put each option into the blank ____ and judge the whole sentence: is it grammatical and does it "
              "make sense in business English? Be strict: count an option as working if a careful native "
              "editor would accept it. List every working letter in fits.")
    try:
        out = llm.ask(FitOut, FIT_SYSTEM, prompt, temperature=0, seed=0)
    except OllamaError:
        return False
    others = set(out.fits) - {q["answer"]}
    if others:
        log.info("second answer %s: %s", sorted(others), q["stem"])
    if q["answer"] not in out.fits:   # the key itself does not read right ("the product's competitive")
        log.info("answer %s does not fit: %s", q["answer"], q["stem"])
    return not others and q["answer"] in out.fits


def drafts(conn, limit: int) -> list[tuple[str, str, dict]]:
    """Part 5 drafts waiting from before automatic publishing: (settings key, model, pack)."""
    rows = conn.execute("SELECT key, value_json FROM settings WHERE key GLOB 'candidate:*:part5:*' "
                        "ORDER BY updated_at LIMIT ?", (limit,)).fetchall()
    out = []
    for key, raw in rows:
        data = json.loads(raw)
        out.append((key, data.get("model") or "", data["pack"]))
    return out


def vet(llm, pack: dict, families: list[list[str]], d=None) -> str | None:
    """The checks a new item passes, for a draft made before them: None = publish, otherwise the reason."""
    q = pack["questions"][0]
    answer = q["options"]["ABCD".index(q["answer"])]["text"]
    if word_count(q["stem"]) < MIN_WORDS:
        return "too short"
    core = pack.get("core_word")
    if core and leaks(q["stem"], answer, family_of(core, families)):
        return "leaks the answer"
    if echoes(q["stem"], answer) or double_determiner(q["stem"], answer):
        return "word next to the blank"
    if d is not None and (reason := part5_checks.problem(d, q["stem"], answer)):
        return reason
    if not single_answer(llm, q):
        return "second answer"
    if not part5_checks.reads_right(llm, q["stem"], answer):
        return "does not read right"
    return None


# ── Chinese for the answer page (#11) ───────────────────────────────────────

TRANSLATE_SYSTEM = ("You translate English business sentences into natural Traditional Chinese as used in Taiwan. "
                    "Reply with JSON only.")


class TranslateOut(BaseModel):
    zh: str = Field(max_length=300)


class PassageZhOut(BaseModel):
    zh: str = Field(max_length=1200)   # a Part 6/7 paragraph (#25)


def full_sentence(q: dict) -> str:
    """The stem with the right answer in the blank."""
    answer = q["options"]["ABCD".index(q["answer"])]["text"]
    return q["stem"].replace(BLANK_STEM, answer, 1)


def translate(llm, sentence: str, passage: bool = False, word_zh=None) -> str:
    """🤖 Taiwan Chinese for one sentence (or, with passage, a Part 6/7 paragraph, question or option);
    '' when the model fails or the result is not Chinese. With passage, `word_zh(word)` (a dictionary meaning)
    may stand in for up to two English words the model kept leaving untranslated ("Technician們")."""
    best: tuple[str, list[str]] | None = None
    what = "text" if passage else "sentence"
    prompt = (f"Translate this English {what} into Traditional Chinese (Taiwan). Translate the whole meaning "
              f"naturally; keep product and person names as they are.\n{sentence}")
    # hints go into the system message: in the prompt the 7B model translates them along with the text
    base = TRANSLATE_SYSTEM + (" Amounts written with $ are US dollars (美元), never 新臺幣." if "$" in sentence else "")
    schema = PassageZhOut if passage else TranslateOut
    left: list[str] = []
    for attempt in range(3 if passage else 2):   # another try when the first is not clean Chinese
        system = base
        if left:   # the same seed and prompt give the same slip: name the words it left in English
            system += f" Translate these English words into Chinese as well: {', '.join(left)}."
        try:
            out = llm.ask(schema, system, prompt, temperature=0.2 + 0.3 * attempt, seed=attempt)
        except OllamaError as e:
            log.info("translation failed: %s", e)
            continue
        text = zh(out.zh)
        latin = len(re.findall(r"[A-Za-z]", text))
        kana = re.search(r"[\u3040-\u30ff]", text)   # the 7B model sometimes slips into Japanese
        shouted = re.search(r"[A-Z]{4,}", text)         # an English word left untranslated ("TRADE SHOW")
        # a paragraph may keep names ("Harbor Fitness Club"), not ordinary words ("新 desks", "Instructor")
        names = set(re.findall(r"\b[A-Z][A-Za-z]*", sentence))   # capitalized in the English: a name may stay
        left = [w for w in re.findall(r"[A-Za-z]{2,}", text) if w not in names] if passage else []
        stray = bool(left)
        enough = (len(_CJK_RE.findall(text)) >= 2 and not stray) if passage else \
            (len(_CJK_RE.findall(text)) >= 4 and latin <= len(text) // 3)   # a header line may be mostly a name
        if "$" in sentence and re.search(r"臺幣|台幣", text):   # "$12" is not NT$12
            continue
        if enough and not kana and not shouted:
            return text
        if passage and left and not kana and len(_CJK_RE.findall(text)) >= 2 and (best is None or len(left) < len(best[1])):
            best = (text, left)
    # only nouns the model treated as names ("Technician們"); a verb phrase ("Reach us") would come out wrong
    if best and word_zh and len(best[1]) <= 2 and all(w[0].isupper() for w in best[1]):
        text, words = best
        for w in words:
            meaning = word_zh(w)
            if not meaning:
                return ""
            text = re.sub(rf"\s*(?<![A-Za-z]){re.escape(w)}(?![A-Za-z])\s*", meaning, text, count=1)   # "Technician們"
        return text
    return ""


def gloss(d, text: str) -> str | None:
    """📖 A short dictionary meaning for an option ("equality" → "n. 平等；均等"); None when not found."""
    words = re.findall(r"[A-Za-z]+", text)
    for query in ([text.strip()] if len(words) > 1 else []) + words[-1:]:
        r = d.lookup(query)
        entry = r.as_written or r.lemma
        sense = next((s for s in (entry.senses if entry else []) if s.meanings), None)
        if sense:
            meaning = "；".join(sense.meanings[:2])
            return f"{sense.pos.rstrip('.')}. {meaning}" if sense.pos else meaning
    return None


def untranslated(conn, limit: int) -> list[tuple[str, int | str, dict]]:
    """Published questions and drafts still without a translation: ("q", question id, q) / ("draft", key, q)."""
    out: list[tuple[str, int | str, dict]] = []
    for r in conn.execute(
            """SELECT q.id, q.stem, q.options_json, q.answer FROM questions q JOIN packs p ON p.id = q.pack_id
               WHERE p.genre = ? AND q.status = 'active' AND q.stem_zh IS NULL ORDER BY q.id LIMIT ?""",
            (GENRE, limit)):
        out.append(("q", r[0], {"stem": r[1], "options": json.loads(r[2]), "answer": r[3]}))
    for key, raw in conn.execute("SELECT key, value_json FROM settings WHERE key GLOB 'candidate:*:part5:*'"):
        if len(out) >= limit:
            break
        q = ((json.loads(raw).get("pack") or {}).get("questions") or [{}])[0]
        if "stem_zh" not in q and q.get("stem"):
            out.append(("draft", key, q))
    return out[:limit]


def save_translation(conn, kind: str, ref, text: str) -> None:
    if kind == "q":
        conn.execute("UPDATE questions SET stem_zh = ? WHERE id = ?", (text, ref))
        return
    row = conn.execute("SELECT value_json FROM settings WHERE key = ?", (ref,)).fetchone()
    if row:
        data = json.loads(row[0])
        data["pack"]["questions"][0]["stem_zh"] = text
        conn.execute("UPDATE settings SET value_json = ? WHERE key = ?", (json.dumps(data, ensure_ascii=False), ref))


def used_cores(conn) -> set[str]:
    """Core words of published Part 5 items and of drafts still waiting for review. A question taken down does not
    use up its word: the word needs a good question instead (#34)."""
    used = {r[0].lower() for r in conn.execute(
        "SELECT core_word FROM packs WHERE genre = ? AND core_word IS NOT NULL AND status NOT IN ('retired', 'rejected')",
        (GENRE,))}
    for (raw,) in conn.execute("SELECT value_json FROM settings WHERE key GLOB 'candidate:*:part5:*'"):
        core = (json.loads(raw).get("pack") or {}).get("core_word")
        if core:
            used.add(core.lower())
    return used


def looked_up(conn) -> list[str]:
    return [r[0] for r in conn.execute(
        """SELECT DISTINCT w.lemma FROM lookups l JOIN words w ON w.id = l.word_id
           WHERE l.status = 'done' AND w.status = 'learning' ORDER BY l.id DESC""")]
