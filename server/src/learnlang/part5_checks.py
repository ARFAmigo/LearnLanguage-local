"""Does the answer really work in the blank? (#34)

Reading all 538 published Part 5 questions by hand (#33) found 123 with a wrong answer that had passed the model's own
checks ("has been ____" → decline, "subscribe the newsletter"). These rules catch the common patterns without the
model. They only speak up when the words around the blank are clear; None means no problem was found.
"""

from __future__ import annotations

import logging
import re

from pydantic import BaseModel, Field

from learnlang.enrich import _POS_GROUP, _pos_group
from learnlang.generator import BLANK_STEM
from learnlang.ollama import OllamaError

log = logging.getLogger(__name__)

_BE = {"am", "is", "are", "was", "were", "be", "been", "being"}
_PREPOSITIONS = {"of", "for", "by", "with", "without", "about", "in", "on", "at", "from", "after", "before", "into",
                 "through", "between", "against", "upon", "despite", "during"}
_GERUND_VERBS = {"consider", "considers", "considering", "considered", "avoid", "avoids", "suggest", "suggests",
                 "recommend", "recommends", "finish", "finished", "enjoy", "enjoys"}
_MODAL = {"can", "could", "may", "might", "must", "shall", "should", "will", "would"}
# "to" after these words starts an infinitive, so a base verb must follow
_INFINITIVE = {"decided", "decides", "plan", "plans", "planned", "planning", "need", "needs", "needed", "want", "wants",
               "wanted", "aims", "aimed", "looking", "hopes", "hoped", "agreed", "required", "had", "has", "have",
               "able", "going", "important", "essential", "crucial", "necessary", "advised", "asked", "expected"}
_DETERMINERS = {"a", "an", "the", "my", "your", "his", "her", "its", "our", "their", "this", "that", "these", "those",
                "all", "any", "each", "every", "some", "us", "them", "him", "me"}
# verbs that cannot take an object directly; a determiner right after them means the preposition is missing
_NEEDS_PREPOSITION = {"subscribe", "contribute", "comply", "participate", "depend", "rely", "apologize", "respond",
                      "collaborate", "compete", "belong", "consist", "correspond", "inquire", "insist", "hesitate",
                      "agree", "refer", "appeal", "proceed", "specialize", "succeed"}
# the dictionary lists a rare noun first; in business English these are verbs
_VERBS = {"revise", "employ", "implement"}
_RELATIVES = {"which", "that", "where", "what", "who", "whom", "whose", "how"}
_AN_SOUND = re.compile(r"(?:[aeio]|u(?!ni|se|su|ti|til)|hour|hono|heir)", re.I)


def _words(text: str) -> list[str]:
    return re.findall(r"[a-z']+", text.lower())


def _pos(d, word: str) -> set[str]:
    """Parts of speech of the word as written (organized → v), from the dictionary."""
    r = d.lookup(word)
    out = set()
    for e in (r.as_written, r.lemma if (r.lemma and r.lemma.word.lower() == word.lower()) else None):
        if e:
            out |= {_POS_GROUP[s.pos] for s in e.senses if s.pos in _POS_GROUP}
    if not out and r.lemma:
        out = {_POS_GROUP[s.pos] for s in r.lemma.senses if s.pos in _POS_GROUP}
    return out


def _participle(d, word: str) -> bool:
    if word.endswith("ing"):
        return True
    base = d.lemma_of(word)
    e = d.lookup(base).lemma if base else None
    return bool(e) and word in {w.strip() for w in e.forms.get("過去分詞", "").split(",")}


def problem(d, stem: str, answer: str) -> str | None:
    """Why the answer cannot be right in this sentence, or None."""
    left, _, right = stem.partition(BLANK_STEM)
    before, after = _words(left), _words(re.split(r"[,.;:!?]", right)[0])
    if not before or " " in answer.strip() or not re.fullmatch(r"[A-Za-z'-]+", answer.strip()):
        return None
    if answer.strip().lower() in _RELATIVES and re.match(r"\s*(?:[,.;:!?]|$)", right):
        return "a relative word needs a clause after it"
    if re.search(r"[,.;:!?]\s*$", left):   # the words before the blank belong to another clause
        return None
    word, prev = answer.strip().lower(), before[-1]
    prev2 = before[-2] if len(before) > 1 else ""
    nxt = after[0] if after else ""
    pos = _pos(d, word)
    if not pos:
        return None

    if prev == "a" and _AN_SOUND.match(word) or prev == "an" and not _AN_SOUND.match(word):
        return "a/an does not match the answer"
    inflected = word != (d.lemma_of(word) or word).lower()
    base_verb = "v" in pos and not inflected
    if prev in _MODAL or (prev == "to" and prev2 in _INFINITIVE):
        if not base_verb and "adv" not in pos:
            return "a base verb must follow"
        then = after[1] if len(after) > 1 else ""
        if "adv" not in pos and nxt not in _DETERMINERS and "v" in _pos(d, nxt) \
                and nxt == (d.lemma_of(nxt) or nxt).lower() and (then in _DETERMINERS or _pos(d, nxt) == {"v"}):
            return "two verbs in a row"
    if prev in _BE:
        if not (pos & {"a", "adv"} or _participle(d, word) or "prep" in pos):
            return "a verb or noun cannot follow be like this"
        if "adv" not in pos and not _participle(d, word) and nxt and _participle(d, nxt) and "n" not in _pos(d, nxt):
            return "an adverb is needed before the participle"
    if prev in _PREPOSITIONS | _GERUND_VERBS and base_verb and (word in _VERBS or _pos_group(d, word) == "v"):
        return "a base verb cannot follow this word"
    if prev in {"a", "an", "the"} and pos == {"v"} and not _participle(d, word):
        return "a verb cannot follow an article"
    if word == "capable" and nxt == "to":
        return "capable takes of, not to"
    if "v" in pos and nxt in _DETERMINERS and (d.lemma_of(word) or word).lower() in _NEEDS_PREPOSITION \
            and not (prev in _DETERMINERS):
        return "the verb needs a preposition"
    return None


# ── proofreading ────────────────────────────────────────────────────────────

PROOF_SYSTEM = "You are a careful copy editor for business English. Reply with JSON only."
_SKIP = {"a", "an", "the", "its", "their", "our", "his", "her", "your", "my", "this", "these"}


class ProofOut(BaseModel):
    corrected: str = Field(max_length=400, description="The whole sentence, corrected; unchanged when nothing is wrong")


def _tokens(text: str) -> list[str]:
    return re.findall(r"[a-z0-9'-]+", text.lower())


def _followers(word: str, text: str) -> set[str]:
    words = [w for w in _tokens(text) if w not in _SKIP]
    return {words[i + 1] if i + 1 < len(words) else "." for i, w in enumerate(words) if w == word}


def kept(sentence: str, corrected: str, answer: str) -> bool:
    """True when the corrected sentence still uses the answer, followed by the same word as before."""
    words = _tokens(answer)
    if not words:
        return False
    if any(_tokens(corrected).count(w) < _tokens(sentence).count(w) for w in words):
        return False
    return not _followers(words[-1], corrected) - _followers(words[-1], sentence)


def reads_right(llm, stem: str, answer: str) -> bool:
    """The model proofreads the finished sentence without knowing it is a question. When it replaces the answer, or
    puts another word right after it (subscribe → subscribe to), the answer was not natural there."""
    sentence = stem.replace(BLANK_STEM, answer, 1)
    prompt = ("Correct this sentence. Fix grammar mistakes, wrong word forms, missing prepositions and words that "
              "native speakers would not use here. Change as little as possible; if it is already fine, copy it "
              f"unchanged.\n{sentence}")
    try:
        out = llm.ask(ProofOut, PROOF_SYSTEM, prompt, temperature=0, seed=0)
    except OllamaError:
        return False
    if not kept(sentence, out.corrected, answer):
        log.info("proofreading changed %r: %s → %s", answer, sentence, out.corrected)
        return False
    return True
