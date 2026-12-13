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
import re
import uuid
from datetime import date
from typing import Literal

from pydantic import BaseModel, Field

from learnlang.enrich import _POS_GROUP, _pos_group, _zh_chars
from learnlang.generator import (BLANK_STEM, PASSAGE_SYSTEM as SYSTEM_EN, SYSTEM, Generator, PackRejected, Plan,
                                 _CJK_RE, _explanation_ok, _norm_blank, _shuffle, zh)
from learnlang.levels import shift
from learnlang.ollama import OllamaError

log = logging.getLogger(__name__)

GENRE = "part5"
KIND_LABELS = {"form": "詞性", "vocab": "詞彙", "grammar": "文法"}
ROTATION = ("form", "vocab", "grammar", "form", "vocab", "grammar", "form", "grammar", "vocab", "form")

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

GRAMMAR_POINTS = {
    "preposition": ("a preposition (e.g. in / on / by / during / within / despite)", PREPOSITIONS),
    "conjunction": ("a conjunction or a look-alike preposition (e.g. although / because / unless / despite / "
                    "because of)", CONJUNCTIONS),
    "relative": ("a relative pronoun (who / whom / whose / which / that / where)", RELATIVES),
    "pronoun": ("a personal pronoun in the right case (e.g. he / him / his / himself)", PRONOUNS),
    "tense": ("the right verb tense or form of one common verb (e.g. completed / has completed / will complete / "
              "completing)", None),
}
GRAMMAR_ORDER = ("preposition", "tense", "conjunction", "pronoun", "relative", "tense", "preposition", "conjunction")

_SIMILAR = (
    {"about", "regarding", "concerning"}, {"toward", "towards"},
    {"although", "though", "even though"}, {"despite", "in spite of"},
    {"because of", "due to", "owing to"}, {"provided that", "as long as"},
)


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


def _wrong(out: BaseModel, error_type: str) -> list[tuple[str, str, str]]:
    return [(getattr(out, f"d{i}_text"), error_type, getattr(out, f"d{i}_reason_zh")) for i in (1, 2, 3)]


class Part5Generator(Generator):
    """Reuses the pack generator's model calls, retries and blind solving; adds no passage."""

    def generate_item(self, plan: Plan, kind: str, grammar_point: str = "preposition") -> dict:
        self._deadline = float("inf")
        # Keep the reading generator's collocation fallback out of standalone form items.
        if kind == "form" and len(self._forms(plan.core)) < 4:
            kind = "vocab"
        if kind == "form":
            q = self._form_question(plan)
            core = plan.core
        elif kind == "vocab":
            q = self._vocab_question(plan)
            core = plan.core
        else:
            q = self._grammar_question(plan, grammar_point)
            core = None
        return {
            "slug": f"p5-{date.today():%Y%m%d}-{uuid.uuid4().hex[:8]}",
            "genre": GENRE, "scene": plan.scene.zh, "title": KIND_LABELS[kind], "passage": "",
            "core_word": core, "review_words": [], "level": plan.level, "questions": [q],
        }

    def _blind_ok(self, q: dict, context: str | None) -> bool:
        # Catch a second sentence without splitting common titles or initials.
        stem = re.sub(r"\b(?:Mr|Mrs|Ms|Dr|[A-Z])\.", "", q["stem"])
        if re.search(r"[.!?]\s+[A-Z]", stem):
            return False
        if re.search(r"[*#]|_zh|_{5,}", stem):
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
        return super()._blind_ok(q, context)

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
            "the blank, alt_1..alt_5 = plausible-looking wrong words (not synonyms)."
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
            proposed = [getattr(out, f"alt_{i}").strip() for i in range(1, 6)]
            wrong = self._vocab_distractors(core, correct, group, plan.level, proposed)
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
        out: list[str] = []
        # at most one model-proposed look-alike (challenge) — more of them too often make a second right answer
        plausible = [w for w in (proposed or []) if re.fullmatch(r"[A-Za-z]+", w)]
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
            + (" Fill in the field verb with the base verb." if point == "tense" else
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
                    return any(w.lower() == verb or (self.d.lemma_of(w) or "").lower() == verb
                               for w in re.findall(r"[A-Za-z]+", t))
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


def kind_for(i: int) -> str:
    return ROTATION[i % len(ROTATION)]


def grammar_point_for(i: int) -> str:
    return GRAMMAR_ORDER[i % len(GRAMMAR_ORDER)]
