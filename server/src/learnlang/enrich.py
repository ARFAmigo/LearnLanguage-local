"""Grow the word web: ask the model for related words, keep only what the dictionary can back up.

For one word the model proposes up to two of each relation, each with a zh-TW note and an English example:
  family       derived words of the same root (reimburse → reimbursement)
  collocation  phrases built with the word (comply → comply with)
  nuance       near-synonyms, with how they differ (postpone ↔ delay)
  contrast     opposites or easily confused words (accept ↔ except)
Checks (anything failing is dropped, the rest is kept):
  · every target word exists in ECDICT; the target is a different lemma from the word itself
  · family words share the first letters of the word; collocations contain the word
  · near-synonyms share at least one Chinese character in their dictionary meanings
  · the example sentence really contains the target; notes are Chinese, examples are English
"""

from __future__ import annotations

import logging
import re
import sqlite3

from pydantic import BaseModel, Field

from learnlang import db, repo
from learnlang.dictionary import Dictionary
from learnlang.generator import zh
from learnlang.ollama import Ollama, OllamaError

log = logging.getLogger(__name__)

PER_TYPE = 2
_CJK = re.compile(r"[㐀-鿿]")
_WORD = re.compile(r"[A-Za-z][A-Za-z'-]*")
# characters too common in dictionary meanings to show that two words mean the same thing
_ZH_STOP = set("的地得之者使被把對於與和或及其一不了在是有為以人性化度物")

TYPES = ("family", "collocation", "nuance", "contrast")


class PairOut(BaseModel):
    item_1: str = Field(description="English word or phrase, or empty string.")
    example_1: str = Field(description="One short English business sentence that uses item_1.")
    item_2: str = Field(description="English word or phrase, or empty string.")
    example_2: str = Field(description="One short English business sentence that uses item_2.")


class PhraseZhOut(BaseModel):
    phrase_1_zh: str = Field(description="第一個詞組的中文意思（繁體中文，台灣用語），10 字以內。")
    phrase_2_zh: str = Field(description="第二個詞組的中文意思（繁體中文，台灣用語），10 字以內。")


SYSTEM = ("You are an English lexicographer helping a Taiwanese learner preparing for TOEIC. Give only real, "
          "common words and phrases, in English. Return JSON that follows the schema exactly.")
ZH_SYSTEM = "你是英漢辭典編輯。只用繁體中文（台灣用語）回答，依照 JSON 格式。"

ASK = {
    "collocation": 'Give 2 common phrases of 2 to 4 words that contain the exact word "{w}", like "comply with" '
                   'or "make a reservation". Not single words.',
    "nuance": 'Give 2 near-synonyms of "{w}" (single words with a similar meaning, as used in business English).',
    "contrast": 'Give 2 single words that are the opposite of "{w}" or are easily confused with it.',
}


def _family_candidates(d: Dictionary, base: str) -> list[str]:
    """Real dictionary words sharing the beginning of base (the model only chooses among these)."""
    base = base.lower()
    out: list[str] = []
    # longer shared beginnings first (compl- before comp-), then common words first
    for cut in (1, 2):
        stem = base[:max(4, len(base) - cut)]
        rows = d.conn.execute(
            """SELECT word FROM entries WHERE word_lc >= ? AND word_lc < ? AND lemma IS NULL AND frq > 0
                 AND level IS NOT NULL AND word NOT GLOB '*[^a-z]*' AND word_lc != ? ORDER BY frq LIMIT 20""",
            (stem, stem + "\uffff", base)).fetchall()
        out += [r[0] for r in rows if r[0] not in out]
    return out[:30]


_POS_GROUP = {"n.": "n", "v.": "v", "vt.": "v", "vi.": "v", "a.": "a", "adj.": "a", "adv.": "adv"}


def _pos_group(d: Dictionary, word: str) -> str | None:
    e = d.lookup(word).lemma
    return next((_POS_GROUP.get(s.pos or "") for s in e.senses if s.pos in _POS_GROUP), None) if e else None


def _dict_note(d: Dictionary, word: str, prefer: str | None = None) -> str | None:
    """The target's own dictionary meaning; the sense with the same part of speech as the source word
    when there is one (handle as a verb → 處理, not 把手)."""
    r = d.lookup(word)
    e = r.as_written if r.as_written and r.as_written.senses else r.lemma  # booking → 預訂, not book → 書
    if not e or not e.senses:
        return None
    s = next((x for x in e.senses if prefer and _POS_GROUP.get(x.pos or "") == prefer), e.senses[0])
    return f"{s.pos or ''} {'；'.join(s.meanings[:4])}".strip()


def _contains(text: str, target: str, d: Dictionary) -> bool:
    """Every word of target appears in text (inflections allowed)."""
    tokens = [t.lower() for t in _WORD.findall(text)]
    lemmas = (set(tokens) | {(d.lemma_of(t) or "").lower() for t in tokens}) - {""}
    return all(w.lower() in lemmas or (d.lemma_of(w) or "").lower() in lemmas for w in target.split())


def _zh_chars(d: Dictionary, word: str) -> set[str]:
    e = d.lookup(word).lemma
    if not e:
        return set()
    return {c for s in e.senses for m in s.meanings for c in m if _CJK.match(c)} - _ZH_STOP


def check_relation(d: Dictionary, word: str, kind: str, target: str, note: str, example: str) -> str | None:
    """None when the relation is acceptable, otherwise the reason it was dropped."""
    target = target.strip().strip(".")
    if not target:
        return "empty"
    if not re.fullmatch(r"[A-Za-z][A-Za-z' -]*", target):
        return "not an English word"
    if not _CJK.search(note) or len(note.strip()) < 4:
        return "note is not Chinese"
    if _CJK.search(example) or len(_WORD.findall(example)) < 4:
        return "example is not an English sentence"
    if not _contains(example, target, d):
        return "example does not use the target"
    base = (d.lookup(word).lemma.word if d.lookup(word).lemma else word).lower()
    parts = target.lower().split()

    if kind == "collocation":
        if not 2 <= len(parts) <= 4:
            return "collocation must be 2-4 words"
        if not any(p == base or (d.lemma_of(p) or "") == base for p in parts):
            return "collocation does not contain the word"
        if any(d.lookup(p).lemma is None for p in parts):
            return "unknown word in collocation"
        return None

    if len(parts) != 1:
        return "must be a single word"
    entry = d.lookup(target).lemma
    if entry is None:
        return "not in the dictionary"
    if entry.word.lower() == base:
        return "same word"
    if kind == "family" and target.lower()[:4] != base[:4]:
        return "not the same word family"
    if kind == "nuance" and not (_zh_chars(d, target) & _zh_chars(d, base)):
        return "meanings do not overlap"
    if kind == "contrast" and (_zh_chars(d, target) & _zh_chars(d, base)):
        return "looks like a synonym, not a contrast"
    return None


def _propose(llm: Ollama, d: Dictionary, lemma: str, meaning: str, kind: str, seed: int) -> list[tuple[str, str]]:
    if kind == "family":
        cands = _family_candidates(d, lemma)
        if not cands:
            return []
        prompt = (f'Word: "{lemma}" ({meaning}).\nCandidates: {", ".join(cands)}.\n'
                  f'Pick up to 2 candidates that belong to the same word family as "{lemma}" (derived from it, '
                  "like decide → decision, decisive). Ignore words that only look similar. Use them exactly as "
                  "written in the list; leave items empty if none fit.")
    else:
        prompt = f'Word: "{lemma}" ({meaning}).\n' + ASK[kind].format(w=lemma)
    try:
        out = llm.ask(PairOut, SYSTEM, prompt, temperature=0.3, seed=seed)
    except OllamaError as err:
        log.info("%s relations failed for %s: %s", kind, lemma, err)
        return []
    pairs = [(out.item_1.strip().strip("."), out.example_1.strip()), (out.item_2.strip().strip("."), out.example_2.strip())]
    if kind == "family":
        allowed = {c.lower() for c in _family_candidates(d, lemma)}
        pairs = [(t, ex) for t, ex in pairs if t.lower() in allowed]
    return [(t, ex) for t, ex in pairs if t]


def enrich_word(conn: sqlite3.Connection, d: Dictionary, llm: Ollama, word_id: int, seed: int = 1) -> int:
    """Ask for each kind of relation of one word and store the ones that pass. Returns edges added."""
    lemma = conn.execute("SELECT lemma FROM words WHERE id = ?", (word_id,)).fetchone()["lemma"]
    e = d.lookup(lemma).lemma
    meaning = "; ".join(f"{s.pos or ''} {'、'.join(s.meanings[:3])}" for s in (e.senses[:2] if e else []))

    accepted: list[tuple[str, str, str, str | None]] = []  # kind, target, example, note
    seen: set[str] = set()
    for i, kind in enumerate(TYPES):
        for target, example in _propose(llm, d, lemma, meaning, kind, seed + i):
            if target.lower() in seen:
                continue
            prefer = None if kind == "family" else _pos_group(d, lemma)  # family words change part of speech
            note = _dict_note(d, target, prefer) if kind != "collocation" else None
            reason = check_relation(d, lemma, kind, target, note or "中文說明", example)
            if reason:
                log.info("drop %s %s → %s: %s", kind, lemma, target, reason)
                continue
            seen.add(target.lower())
            accepted.append((kind, target, example, note))

    # collocations are not in the dictionary as phrases: one small Chinese-only call for their meaning
    phrases = [a for a in accepted if a[0] == "collocation"]
    if phrases:
        listed = "\n".join(f"{n + 1}. {a[1]}（例句：{a[2]}）" for n, a in enumerate(phrases))
        try:
            zh_out = llm.ask(PhraseZhOut, ZH_SYSTEM, f"請寫出這些英文詞組的中文意思：\n{listed}", temperature=0, seed=seed)
            notes = [zh_out.phrase_1_zh, zh_out.phrase_2_zh]
        except OllamaError:
            notes = ["", ""]
        for n, a in enumerate(phrases):
            note = notes[n].strip() if n < len(notes) else ""
            idx = accepted.index(a)
            accepted[idx] = (a[0], a[1], a[2], zh(note) if _CJK.search(note) else None)

    for kind, target, example, note in accepted:
        pos = ""
        if kind == "family":
            te = d.lookup(target).lemma
            pos = next((s.pos for s in te.senses if s.pos), "") if te else ""
        repo.ensure_edge(conn, word_id, {"edge_type": kind,
                                         "edge_target": target if kind == "collocation" else target.lower(),
                                         "edge_target_pos": pos or "", "note_zh": note}, example, "llm")
    conn.execute("UPDATE words SET enriched = 1, updated_at = ? WHERE id = ?", (db.now_iso(), word_id))
    return len(accepted)


def words_to_enrich(conn: sqlite3.Connection, limit: int) -> list[int]:
    """Looked-up words first (newest first), then other words still being learned."""
    rows = conn.execute(
        """SELECT w.id FROM words w
           LEFT JOIN (SELECT word_id, MAX(id) AS last FROM lookups GROUP BY word_id) l ON l.word_id = w.id
           WHERE w.enriched = 0 AND w.status = 'learning' AND w.lang = 'en'
           ORDER BY l.last IS NULL, l.last DESC, w.id LIMIT ?""", (limit,)).fetchall()
    return [r[0] for r in rows]
