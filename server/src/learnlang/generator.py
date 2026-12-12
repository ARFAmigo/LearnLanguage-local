"""Generate question packs with the local model.

Pipeline for one pack (every model call uses a small flat schema):
  1. passage   — the model marks one sentence-initial transition with {{...}}; Python turns it into [[B1]],
                 so the context_cloze answer is whatever the passage itself used.
  2. form_cloze, context_cloze, comprehension — one call each. The model writes the correct option plus
                 three wrong ones; Python shuffles them and picks the answer letter (no position bias).
  3. rule checks (learnlang.validate) + cheap guards (connector synonyms, verbatim copying)
  4. blind solve — temperature 0, no answer given; must pick the key and judge exactly one option as fitting.
Each step gets up to three tries; a question that still fails rejects the whole pack.
"""

from __future__ import annotations

import logging
import random
import re
import time
import uuid
from dataclasses import dataclass, field
from datetime import date
from typing import Literal

import opencc
from pydantic import BaseModel, Field

from learnlang.dictionary import Dictionary
from learnlang.ollama import Ollama, OllamaError
from learnlang.profiles import Profile, Scene
from learnlang.validate import BLANK_PACK, BLANK_STEM, LETTERS, _appears, check_pack, count_length

log = logging.getLogger(__name__)
_cc = opencc.OpenCC("s2twp")


def zh(text: str) -> str:
    """Taiwan Traditional Chinese, applied only to Chinese fields after validation."""
    return _cc.convert(text.strip())


class PackRejected(Exception):
    pass


# ── schemas (flat, one level) ───────────────────────────────────────────────

_REASON = "繁體中文（台灣）：為什麼這個選項錯，一句話。"


class PassageOut(BaseModel):
    title: str = Field(description="English subject line, headline or chat topic, under 10 words.")
    passage: str = Field(description="The full English text, 140-160 words, paragraphs separated by blank lines.")
    transition: str = Field(description="The transition word or phrase you used at the start of one sentence, e.g. However.")


class FormQOut(BaseModel):
    stem: str = Field(description="One new English business sentence with exactly one blank written as ____")
    correct: str = Field(description="The only English option that correctly fills the blank.")
    explanation_zh: str = Field(description="繁體中文（台灣）：正解為什麼正確，說明詞性或搭配重點，2-3 句。")
    d1_text: str = Field(description="Wrong option 1, in English.")
    d1_error_type: Literal["form", "collocation"]
    d1_reason_zh: str = Field(description=_REASON)
    d2_text: str = Field(description="Wrong option 2, in English.")
    d2_error_type: Literal["form", "collocation"]
    d2_reason_zh: str = Field(description=_REASON)
    d3_text: str = Field(description="Wrong option 3, in English.")
    d3_error_type: Literal["form", "collocation"]
    d3_reason_zh: str = Field(description=_REASON)


class ConnectorQOut(BaseModel):
    explanation_zh: str = Field(description="繁體中文（台灣）：空格前後兩句是什麼邏輯關係、為什麼正解正確，2-3 句。")
    d1_text: str = Field(description="Wrong English transition 1, e.g. Moreover.")
    d1_error_type: Literal["contrast", "nuance"]
    d1_reason_zh: str = Field(description=_REASON)
    d2_text: str = Field(description="Wrong English transition 2, e.g. Moreover.")
    d2_error_type: Literal["contrast", "nuance"]
    d2_reason_zh: str = Field(description=_REASON)
    d3_text: str = Field(description="Wrong English transition 3, e.g. Moreover.")
    d3_error_type: Literal["contrast", "nuance"]
    d3_reason_zh: str = Field(description=_REASON)


class ComprehensionQOut(BaseModel):
    stem: str = Field(description="An English TOEIC Part 7 question about a detail or inference in the passage.")
    correct: str = Field(description="The correct answer, paraphrased (do not copy 4+ words in a row from the passage).")
    evidence: str = Field(description="One sentence copied EXACTLY, word for word, from the passage that proves the answer.")
    explanation_zh: str = Field(description="繁體中文（台灣）：原文哪裡支持正解、正解如何換句話說，2-3 句。")
    d1_text: str = Field(description="Wrong option 1 in English: plausible but not supported by the passage.")
    d1_reason_zh: str = Field(description=_REASON)
    d2_text: str = Field(description="Wrong option 2 in English: plausible but not supported by the passage.")
    d2_reason_zh: str = Field(description=_REASON)
    d3_text: str = Field(description="Wrong option 3 in English: plausible but not supported by the passage.")
    d3_reason_zh: str = Field(description=_REASON)


class BlindOut(BaseModel):
    reasoning: str = Field(description="One or two short English sentences: the clue in the sentence or passage.")
    answer: Literal["A", "B", "C", "D"]


# ── prompts ─────────────────────────────────────────────────────────────────

PASSAGE_SYSTEM = ("You are an experienced TOEIC Reading item writer. Write natural, modern business English at TOEIC "
                  "level. Write in English only. Return JSON that follows the schema exactly.")

SYSTEM = ("You are an experienced TOEIC Reading item writer. Questions and options are always in English. "
          "Only the fields ending in _zh are written in Traditional Chinese as used in Taiwan. "
          "Return JSON that follows the schema exactly.")

BLIND_SYSTEM = ("You are a careful TOEIC test taker. Find the clue, then choose the single best answer. "
                "Return JSON that follows the schema exactly.")

# How to write for each learner level (CEFR). TOEIC texts sit around B1–B2.
LEVEL_STYLE = {
    "A1": "Write for a CEFR A1 learner: very short simple sentences, only the most common everyday words.",
    "A2": "Write for a CEFR A2 learner: short sentences, common words, simple present/past/future.",
    "B1": "Write for a CEFR B1 learner: clear sentences, common business vocabulary, few idioms.",
    "B2": "Write for a CEFR B2 learner: natural business English with some complex sentences.",
    "C1": "Write for a CEFR C1 learner: sophisticated business English, precise vocabulary, varied structures.",
    "C2": "Write for a CEFR C2 learner: fully natural, nuanced professional English.",
}

GENRE_RULES = {
    "email": "Write a business email. Start with a greeting line (e.g. 'Hi Daniel,') and end with a sign-off, "
             "the sender's name and department.",
    "notice": "Write a notice or announcement to employees or customers. No greeting or sign-off.",
    "chat": "Write an online chat between two people. Every line must look exactly like "
            "'Full Name (7:42 P.M.): message'. Use 7 to 9 lines of 12 to 20 words each.",
}

# A wrong transition from the same group as the answer could also be correct → reject it.
CONNECTOR_GROUPS = [
    {"however", "nevertheless", "nonetheless", "but", "yet", "still", "even so", "that said", "on the other hand"},
    {"in addition", "moreover", "furthermore", "additionally", "also", "besides", "what's more", "plus"},
    {"therefore", "as a result", "consequently", "thus", "hence", "accordingly", "so", "for this reason"},
    {"otherwise", "or else", "if not"},
    {"instead", "rather", "alternatively"},
    {"meanwhile", "in the meantime", "at the same time"},
    {"for example", "for instance"},
    {"in fact", "actually", "indeed"},
    {"finally", "lastly", "in the end", "eventually"},
]

# positions right after a sentence end, a line break, or a chat prefix "Name (7:42 P.M.): "
_SENT_START_RE = re.compile(r"(?:(?<=[.!?])[ \t]+|\n\s*|(?<=\):)[ \t]*)")


@dataclass
class Plan:
    core: str
    review: list[str]
    genre: str
    scene: Scene
    seed: int = field(default_factory=lambda: random.randint(1, 1_000_000))
    level: str = "B1"  # the learner's CEFR level


def _senses(d: Dictionary, word: str, limit: int = 3) -> str:
    e = d.lookup(word).lemma
    if not e:
        return word
    return "; ".join(f"{s.pos or ''} {'、'.join(s.meanings[:3])}".strip() for s in e.senses[:limit])


_KNOWN_CONNECTORS = set().union(*CONNECTOR_GROUPS)
_CJK_RE = re.compile(r"[\u3040-\u30ff\u3400-\u9fff\uff00-\uffef]")


def _pick_transition(text: str, preferred: str) -> tuple[str, str] | None:
    """Blank one sentence-initial transition: the one the model reported, else the first known connector
    found at a sentence start. Returns (passage with [[B1]], connector as written)."""
    found = []
    for m in _SENT_START_RE.finditer(text):
        rest = text[m.end():]
        for cand in sorted(_KNOWN_CONNECTORS, key=len, reverse=True):
            nxt = rest[len(cand):len(cand) + 1]
            if rest.lower().startswith(cand) and nxt in (" ", ","):
                found.append((m.end(), rest[:len(cand)]))
                break
    found = [f for f in found if f[0] > 0]  # never blank the very first word
    if not found:
        return None
    pref = preferred.strip().rstrip(",").lower()
    pos, word = next((f for f in found if f[1].lower() == pref), found[0])
    return (text[:pos] + BLANK_PACK + text[pos + len(word):]).strip(), word


def _same_group(a: str, b: str) -> bool:
    a, b = a.strip().lower().rstrip(","), b.strip().lower().rstrip(",")
    return a == b or any(a in g and b in g for g in CONNECTOR_GROUPS)


def _norm_blank(stem: str) -> str:
    """Models write the blank as _, ___, ______, (blank), [blank] ... → ____"""
    stem = re.sub(r"\(\s*blank\s*\)|\[\s*blank\s*\]|\.{4,}|…{2,}", BLANK_STEM, stem, flags=re.I)
    return re.sub(r"_{2,}|(?<![A-Za-z0-9])_(?![A-Za-z0-9])", BLANK_STEM, stem)


def _trim_chat(text: str, max_len: int, unit: str, keep: list[str]) -> str:
    """Drop chat lines from the end until the text fits; never drop a line holding a word in keep."""
    lines = [l for l in text.split("\n") if l.strip()]
    while count_length("\n".join(lines), unit) > max_len and len(lines) > 4:
        last = lines[-1].lower()
        if any(k.lower() in last for k in keep):
            break
        lines.pop()
    return "\n\n".join(lines)


def _words(text: str) -> list[str]:
    return re.findall(r"[a-z0-9']+", text.lower())


def _match_sentence(evidence: str, passage: str) -> str | None:
    """The passage sentence the evidence quotes. Small differences in punctuation, quotes or case are
    tolerated; the returned text is always copied from the passage itself."""
    target = _words(evidence)
    if len(target) < 4:
        return None
    joined = " ".join(target)
    for sent in re.split(r"(?<=[.!?])\s+|\n+", passage):
        sent = sent.strip()
        if sent and (joined in " ".join(_words(sent))):
            # keep only the quoted part when the evidence is a clause of a longer sentence
            return sent if len(_words(sent)) - len(target) <= 3 else _slice(sent, target)
    return None


def _slice(sentence: str, target: list[str]) -> str | None:
    tokens = list(re.finditer(r"[A-Za-z0-9']+", sentence))
    low = [t.group(0).lower() for t in tokens]
    for i in range(len(low) - len(target) + 1):
        if low[i:i + len(target)] == target:
            return sentence[tokens[i].start():tokens[i + len(target) - 1].end()]
    return None


_STOP = set("a an the of to in on for and or but is are was were be been with by at from this that these those "
             "it its we our you your they their he she his her will would can could should may might has have had "
             "do does did not as about into than then so such which who what when where why how".split())


def _content(text: str) -> set[str]:
    return {w for w in _words(text) if w not in _STOP and len(w) > 2}


def _explanation_ok(text: str) -> bool:
    t = text.strip()
    return len(t) >= 10 and not t.endswith(("，", ",", "、", "：", ":"))


def _copies_passage(text: str, passage: str, n: int = 5) -> bool:
    words = re.findall(r"[a-z0-9']+", text.lower())
    src = " " + " ".join(re.findall(r"[a-z0-9']+", passage.lower())) + " "
    return any(f" {' '.join(words[i:i + n])} " in src for i in range(len(words) - n + 1))


def _shuffle(correct: str, wrong: list[tuple[str, str, str]], rng: random.Random) -> tuple[list[dict], str]:
    items = [(correct.strip(), "none", "")] + [(t.strip(), e, zh(r)) for t, e, r in wrong]
    rng.shuffle(items)
    letter = LETTERS[next(i for i, it in enumerate(items) if it[1] == "none")]
    return [{"text": t, "error_type": e, "reason_zh": r} for t, e, r in items], letter


def _wrong(out: BaseModel, with_type: bool) -> list[tuple[str, str, str]]:
    return [(getattr(out, f"d{i}_text"), getattr(out, f"d{i}_error_type") if with_type else "unsupported",
             getattr(out, f"d{i}_reason_zh")) for i in (1, 2, 3)]


PACK_BUDGET_S = 360  # give up on a pack after 6 minutes


class Generator:
    def __init__(self, llm: Ollama, d: Dictionary, profile: Profile, rng: random.Random | None = None,
                 budget_s: float = PACK_BUDGET_S):
        self.llm, self.d, self.profile = llm, d, profile
        self.rng = rng or random.Random()
        self.budget_s = budget_s
        self._deadline = float("inf")

    def _check_time(self) -> None:
        if time.monotonic() > self._deadline:
            raise PackRejected(f"超過 {self.budget_s / 60:.0f} 分鐘上限")

    # ── public ──────────────────────────────────────────────────────────────

    def generate(self, plan: Plan) -> dict:
        self._deadline = time.monotonic() + self.budget_s
        title, passage, connector, review = self._passage(plan)
        filled = passage.replace(BLANK_PACK, connector)
        questions = [
            self._form_question(plan),
            self._connector_question(plan, passage, connector),
            self._comprehension_question(plan, filled, passage, connector),
        ]
        pack = {
            "slug": f"llm-{date.today():%Y%m%d}-{uuid.uuid4().hex[:6]}",
            "genre": plan.genre, "scene": plan.scene.zh, "title": title, "passage": passage,
            "core_word": plan.core, "review_words": review, "questions": questions, "level": plan.level,
        }
        report = check_pack(pack, self.profile, self.d)
        if not report.ok:
            raise PackRejected("; ".join(report.errors))
        return pack

    # ── steps ───────────────────────────────────────────────────────────────

    def _passage(self, plan: Plan) -> tuple[str, str, str, list[str]]:
        p = self.profile
        review = ", ".join(f'"{w}"' for w in plan.review) or "(none)"
        prompt = (
            f"{GENRE_RULES[plan.genre]}\n"
            f"{LEVEL_STYLE.get(plan.level, LEVEL_STYLE['B1'])}\n"
            f"Setting: {plan.scene.en}.\n"
            f"Length: 140-160 words (count carefully; too short will be rejected).\n"
            f'Use the word "{plan.core}" naturally, in this meaning: {_senses(self.d, plan.core)}.\n'
            f"Also use these words naturally (any form): {review}.\n"
            "Start one sentence in the middle of the text with a transition such as However, In addition, "
            "Therefore, Otherwise, Instead or As a result, so that the sentences before and after it make the "
            "logical relationship clear. Put that transition in the field transition.\n"
            "Separate paragraphs (and chat lines) with a blank line. Write everything in English."
        )
        lo, hi = p.passage_min + 10, p.passage_max - 10  # aim inside the allowed range
        for attempt in range(3):
            self._check_time()
            out = self.llm.ask(PassageOut, PASSAGE_SYSTEM, prompt, temperature=0.7, seed=plan.seed + attempt * 101)
            for fix in range(3):
                if plan.genre == "chat":
                    out.passage = _trim_chat(out.passage, p.passage_max - 5, p.passage_unit,
                                             [plan.core, out.transition])
                n = count_length(out.passage, p.passage_unit)
                if p.passage_min <= n <= p.passage_max or fix == 2:
                    break
                log.info("passage length %d, asking for a revision", n)
                change = (f"It has {n} words, which is too short: add about {lo + 5 - n} words of relevant detail."
                          if n < lo else
                          f"It has {n} words, which is too long: remove about {n - hi + 5} words.")
                revise = (f"{prompt}\n\nHere is your draft:\n{out.passage}\n\n{change} Keep the same people, facts "
                          "and the sentence that starts with the transition. Return the full revised text.")
                out = self.llm.ask(PassageOut, PASSAGE_SYSTEM, revise, temperature=0.3, seed=plan.seed + fix)
            if _CJK_RE.search(out.passage + out.title) or "{" in out.passage:
                log.info("passage rejected: not plain English")
                continue
            picked = _pick_transition(out.passage, out.transition)
            if picked is None:
                log.info("passage rejected: no usable transition")
                continue
            passage, connector = picked
            filled = passage.replace(BLANK_PACK, connector)
            n = count_length(filled, p.passage_unit)
            if not p.passage_min <= n <= p.passage_max:
                log.info("passage rejected: length %d", n)
                continue
            if not _appears(plan.core, filled, self.d):
                log.info("passage rejected: core word %s missing", plan.core)
                continue
            review_used = [w for w in plan.review if _appears(w, filled, self.d)]
            return out.title.strip(), passage, connector, review_used
        raise PackRejected("passage failed 3 times")

    def _form_question(self, plan: Plan) -> dict:
        forms = self._forms(plan.core)
        senses = _senses(self.d, plan.core, 2)
        if len(forms) >= 4:
            forms = forms[:4]
            listed = ", ".join(forms)
            prompt = (
                f'Write one TOEIC Part 5 word-form question for "{plan.core}" ({senses}).\n'
                f"The four options are exactly these forms: {listed}.\n"
                "Write a new business sentence with one blank ____ where grammar allows exactly ONE of these forms "
                "(use clues such as auxiliaries, tense markers, articles, subject-verb agreement or a preposition "
                "before the blank). Good: 'The training session has been ____ for next Monday.' (has been + past "
                "participle → scheduled). Bad: 'We discussed the ____.' (a noun and an -ing form could both fit).\n"
                "Put that form in correct and the other three in d1_text, d2_text, d3_text, "
                'all with error_type "form", each with a reason.\n'
                f"Setting of the sentence: {plan.scene.en}."
            )
        else:
            listed = ""
            prompt = (
                f'Write one TOEIC Part 5 collocation question for "{plan.core}" ({senses}).\n'
                f'Write a new business sentence that uses "{plan.core}"; the blank ____ is a short word that must go '
                f'with "{plan.core}" (for example a preposition or a verb, like comply ____ the rules → with).\n'
                "The three wrong options must be the same kind of word (e.g. other prepositions) that are clearly "
                "WRONG with it. Never use synonyms of the correct answer. "
                'error_type "collocation" for all three.\n'
                f"Setting of the sentence: {plan.scene.en}."
            )

        def build(out: FormQOut) -> dict | None:
            out.stem = _norm_blank(out.stem)
            if out.stem.count(BLANK_STEM) != 1:
                log.debug("stem: %s", out.stem)
                log.info("form stem needs exactly one ____")
                return None
            if not _explanation_ok(out.explanation_zh):
                log.info("form explanation too short or cut off")
                return None
            if not listed and any(getattr(out, f"d{i}_error_type") != "collocation" for i in (1, 2, 3)):
                log.info("collocation question with wrong error types")
                return None
            if not listed and plan.core.lower() not in out.stem.lower():
                log.info("collocation stem does not contain the core word")
                return None
            if listed:
                given = {out.correct.strip().lower()} | {getattr(out, f"d{i}_text").strip().lower() for i in (1, 2, 3)}
                if given != {f.lower() for f in forms}:
                    log.info("form options differ from the dictionary forms")
                    return None
            options, answer = _shuffle(out.correct, _wrong(out, True), self.rng)
            return {"qtype": "form_cloze", "stem": out.stem.strip(), "options": options, "answer": answer,
                    "explanation_zh": zh(out.explanation_zh), "target": self._form_target(plan.core, out)}

        return self._with_retry(FormQOut, prompt, plan.seed + 7, build, context=None)

    def _forms(self, word: str) -> list[str]:
        """The word plus its dictionary inflections (no lemma / variant links), without duplicates."""
        e = self.d.lookup(word).lemma
        if not e:
            return [word]
        out = [e.word]
        for kind, value in e.forms.items():
            if kind in ("lemma", "lemma_kinds"):
                continue
            for v in value.split(","):
                v = v.strip()
                if v and " " not in v and v.lower() not in {o.lower() for o in out}:
                    out.append(v)
        return out

    def _connector_question(self, plan: Plan, passage: str, connector: str) -> dict:
        shown = passage.replace(BLANK_PACK, "____")
        prompt = (
            f"Passage (one transition removed and shown as ____):\n{shown}\n\n"
            f'The original transition was "{connector}". Write three WRONG transitions that would fit grammatically '
            "in that position but give the wrong logical relationship (error_type contrast) or a clearly wrong "
            "tone or strength (error_type nuance). None of them may also work there: do not use synonyms of "
            f'"{connector}". Capitalize them the same way.'
        )

        def build(out: ConnectorQOut) -> dict | None:
            if not _explanation_ok(out.explanation_zh):
                log.info("connector explanation too short or cut off")
                return None
            wrong = _wrong(out, True)
            if any(_same_group(t, connector) for t, _, _ in wrong):
                log.info("connector distractor is a synonym of %s", connector)
                return None
            options, answer = _shuffle(connector, wrong, self.rng)
            return {"qtype": "context_cloze", "stem": f"Choose the best word or phrase to fill in {BLANK_PACK}.",
                    "options": options, "answer": answer, "explanation_zh": zh(out.explanation_zh), "target": None}

        return self._with_retry(ConnectorQOut, prompt, plan.seed + 13, build, context=shown)

    def _comprehension_question(self, plan: Plan, filled: str, passage: str, connector: str) -> dict:
        prompt = (
            f"Passage:\n{filled}\n\n"
            "Write one TOEIC Part 7 question about a specific detail or a simple inference. Do not ask about "
            "transition words. The correct answer must be a paraphrase. The evidence must be copied exactly from "
            "the passage. The three wrong options must be plausible but not supported by the passage."
        )

        def build(out: ComprehensionQOut) -> dict | None:
            if not out.stem.strip().endswith("?"):
                log.info("comprehension stem is not a question")
                return None
            if not _explanation_ok(out.explanation_zh):
                log.info("comprehension explanation too short or cut off")
                return None
            ev = _match_sentence(out.evidence, filled)
            if ev is not None and ev not in passage:
                # the sentence starts with the blanked transition: quote what follows it
                ev = re.sub(rf"^{re.escape(connector)}\s*,?\s*", "", ev)
                ev = ev if ev and ev in passage else None
            if ev is None:
                log.info("evidence not found in passage")
                log.debug("evidence: %s", out.evidence)
                return None
            if len(_content(ev) & (_content(out.correct) | _content(out.stem))) < 1:
                log.info("evidence does not relate to the answer")
                return None
            if _copies_passage(out.correct, filled):
                log.info("correct option copies the passage")
                return None
            options, answer = _shuffle(out.correct, _wrong(out, False), self.rng)
            return {"qtype": "comprehension", "stem": out.stem.strip(), "options": options, "answer": answer,
                    "explanation_zh": zh(out.explanation_zh), "evidence": ev, "target": None}

        return self._with_retry(ComprehensionQOut, prompt, plan.seed + 29, build, context=filled)

    # ── helpers ─────────────────────────────────────────────────────────────

    def _with_retry(self, schema, prompt: str, seed: int, build, context: str | None) -> dict:
        for attempt in range(3):
            self._check_time()
            try:
                out = self.llm.ask(schema, SYSTEM, prompt, temperature=0.6, seed=seed + attempt * 101)
            except OllamaError as e:
                log.info("%s failed: %s", schema.__name__, e)
                continue
            q = build(out)
            if q is None:
                continue
            texts = [o["text"].lower() for o in q["options"]]
            if _CJK_RE.search(q["stem"] + " ".join(texts)):
                log.info("English field contains Chinese")
                continue
            if len(set(texts)) != 4:
                log.info("duplicate options")
                continue
            if self._blind_ok(q, context):
                return q
        raise PackRejected(f"{schema.__name__} failed 3 times")

    def _blind_ok(self, q: dict, context: str | None) -> bool:
        """Solve twice without the key, options in original and reversed order; both must pick the key.
        A question with two defensible answers rarely survives the reordering."""
        stem = "Which word or phrase best fills the blank ____?" if q["qtype"] == "context_cloze" else q["stem"]
        rule = ("Choose the option that is fully supported by the passage."
                if q["qtype"] == "comprehension" else
                "Choose the option that is grammatically correct and natural in standard business English.")
        key_text = q["options"][LETTERS.index(q["answer"])]["text"]
        for order in (q["options"], q["options"][::-1]):
            opts = "\n".join(f"{l}. {o['text']}" for l, o in zip(LETTERS, order))
            prompt = (f"Passage:\n{context}\n\n" if context else "") + f"Question: {stem}\n{opts}\n\n{rule}"
            try:
                out = self.llm.ask(BlindOut, BLIND_SYSTEM, prompt, temperature=0, seed=0)
            except OllamaError:
                return False
            picked = order[LETTERS.index(out.answer)]["text"]
            if picked != key_text:
                log.info("blind check failed: key %r, model picked %r", key_text, picked)
                log.debug("question: %s | %s", stem, " / ".join(o["text"] for o in q["options"]))
                return False
        return True

    def _form_target(self, core: str, out: FormQOut) -> dict:
        review = {"cloze": out.stem.strip(), "answer": out.correct.strip()}
        correct = out.correct.strip()
        # the answer is the core word itself (or its inflection) → practise its meaning
        if correct.lower() == core.lower() or (self.d.lemma_of(correct) or "").lower() == core.lower():
            return {"lemma": core, "kind": "sense", "sense_idx": 0, "review": review}
        if any(getattr(out, f"d{i}_error_type") == "collocation" for i in (1, 2, 3)):
            before_blank = out.stem.lower().split(BLANK_STEM)[0]
            phrase = f"{core} {correct}" if core.lower() in before_blank else f"{correct} {core}"
            return {"lemma": core, "kind": "edge", "edge_type": "collocation", "edge_target": phrase, "review": review}
        entry = self.d.lookup(correct).lemma
        pos = next((s.pos for s in entry.senses if s.pos), "") if entry else ""
        return {"lemma": core, "kind": "edge", "edge_type": "family", "edge_target": correct,
                "edge_target_pos": pos or "", "review": review}
