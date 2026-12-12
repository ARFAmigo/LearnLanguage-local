"""Rule checks for a question pack. Shared by hand-written packs and (later) LLM-generated ones.

A pack is a dict:
{
  "slug", "genre", "scene", "title", "passage", "core_word", "review_words": [...],
  "questions": [{
      "qtype", "stem",
      "options": [{"text", "error_type", "reason_zh"} x4],
      "answer": "A".."D", "explanation_zh", "evidence"?,
      "target": null | {"lemma", "kind": "sense"|"edge", "sense_idx"?, "edge_type"?, "edge_target"?,
                        "edge_target_pos"?, "note_zh"?, "review": {"cloze", "answer"}}
  }]
}
"""

from __future__ import annotations

import hashlib
import re
from dataclasses import dataclass, field

from learnlang.dictionary import Dictionary
from learnlang.profiles import Profile

LETTERS = "ABCD"
BLANK_PACK = "[[B1]]"  # blank inside the passage (context_cloze)
BLANK_STEM = "____"  # blank inside a standalone sentence (form_cloze, review cloze)
EDGE_TYPES = {"family", "nuance", "contrast", "collocation"}

_WORD_RE = re.compile(r"\[\[B\d\]\]|[A-Za-z0-9]+(?:['’\-][A-Za-z0-9]+)*")
# Chat lines look like "Kenji Wu (7:42 P.M.): message" — the speaker prefix is not counted.
_CHAT_PREFIX_RE = re.compile(r"^[^\n:]{1,40}\(\d{1,2}:\d{2} [AP]\.M\.\):", re.MULTILINE)


@dataclass
class Report:
    errors: list[str] = field(default_factory=list)
    notes: list[str] = field(default_factory=list)

    @property
    def ok(self) -> bool:
        return not self.errors


def count_length(text: str, unit: str) -> int:
    if unit == "chars":
        return len(re.sub(r"\s", "", text))
    return len(_WORD_RE.findall(_CHAT_PREFIX_RE.sub("", text)))


def fingerprint(stem: str, options: list[dict]) -> str:
    norm = lambda s: re.sub(r"\s+", " ", s.strip().lower())  # noqa: E731
    key = norm(stem) + "|" + "|".join(sorted(norm(o["text"]) for o in options))
    return hashlib.sha1(key.encode()).hexdigest()


def filled_passage(pack: dict) -> str:
    """Passage with [[B1]] replaced by the correct answer of the context_cloze question."""
    passage = pack["passage"]
    for q in pack["questions"]:
        if q["qtype"] == "context_cloze" and q.get("answer") in LETTERS:
            passage = passage.replace(BLANK_PACK, q["options"][LETTERS.index(q["answer"])]["text"])
    return passage


def _appears(word: str, text: str, d: Dictionary) -> bool:
    target = word.lower()
    for token in _WORD_RE.findall(text):
        t = token.lower()
        if t == target or (d.lemma_of(t) or "").lower() == target:
            return True
    return False


def check_pack(pack: dict, profile: Profile, d: Dictionary) -> Report:
    r = Report()
    slug = pack.get("slug", "?")
    err = lambda msg: r.errors.append(f"[{slug}] {msg}")  # noqa: E731
    note = lambda msg: r.notes.append(f"[{slug}] {msg}")  # noqa: E731

    for key in ("slug", "genre", "passage", "core_word", "questions"):
        if not pack.get(key):
            err(f"缺少欄位 {key}")
    if r.errors:
        return r

    if pack["genre"] not in profile.genres:
        err(f"文體 {pack['genre']} 不在設定檔允許的 {profile.genres}")

    length = count_length(pack["passage"], profile.passage_unit)
    if not profile.passage_min <= length <= profile.passage_max:
        err(f"短文長度 {length}，應在 {profile.passage_min}–{profile.passage_max}")
    else:
        note(f"短文長度 {length} {profile.passage_unit}")

    n_cc = sum(q.get("qtype") == "context_cloze" for q in pack["questions"])
    n_blank = pack["passage"].count(BLANK_PACK)
    if n_blank != n_cc or n_cc > 1:
        err(f"短文中有 {n_blank} 個 {BLANK_PACK}，context_cloze 題有 {n_cc} 題（目前只支援各 1 個）")

    answers = []
    for i, q in enumerate(pack["questions"], 1):
        _check_question(q, i, pack, profile, d, err, note)
        answers.append(q.get("answer"))

    if len(answers) >= 3 and len(set(answers)) == 1:
        note(f"所有題目正解都是 {answers[0]}，建議洗牌")

    text = filled_passage(pack)
    for w in [pack["core_word"], *pack.get("review_words", [])]:
        if not _appears(w, text, d):
            err(f"詞彙 {w} 沒有出現在短文中（已比對詞形變化）")
    return r


def _check_question(q, i, pack, profile, d, err, note) -> None:
    tag = f"Q{i}"
    qtype = q.get("qtype")
    if qtype not in profile.qtypes:
        err(f"{tag} 題型 {qtype} 不在設定檔中")
        return
    allowed = profile.qtypes[qtype].errors

    options = q.get("options", [])
    if len(options) != 4:
        err(f"{tag} 需要 4 個選項，目前 {len(options)} 個")
        return
    texts = [o.get("text", "").strip().lower() for o in options]
    if len(set(texts)) != 4:
        err(f"{tag} 選項有重複")

    answer = q.get("answer")
    if answer not in LETTERS:
        err(f"{tag} answer 必須是 A–D")
        return
    for letter, o in zip(LETTERS, options):
        et = o.get("error_type")
        if letter == answer:
            if et != "none":
                err(f"{tag} 正解 {letter} 的 error_type 必須是 none，目前是 {et}")
        elif et not in allowed:
            err(f"{tag} 選項 {letter} 的 error_type {et} 不符合 {qtype} 允許的 {allowed}")
        if letter != answer and not o.get("reason_zh", "").strip():
            err(f"{tag} 選項 {letter} 缺少淘汰理由")
    if not q.get("explanation_zh", "").strip():
        err(f"{tag} 缺少詳細解析")

    stem = q.get("stem", "")
    if qtype == "form_cloze":
        if stem.count(BLANK_STEM) != 1:
            err(f"{tag} form_cloze 題幹需要剛好一個 {BLANK_STEM}")
        if all(o["error_type"] == "form" for k, o in zip(LETTERS, options) if k != answer):
            # word-form question: every option must be a real dictionary word
            info = []
            for o in options:
                res = d.lookup(o["text"])
                if not res.lemma:
                    err(f"{tag} 選項 {o['text']} 在字典中查不到")
                    continue
                e = res.as_written or res.lemma
                pos = "/".join(s.pos for s in e.senses if s.pos) or "?"
                info.append(f"{o['text']}={pos}")
            note(f"{tag} 詞形選項詞性：{', '.join(info)}（請人工確認只有一個合文法）")
    elif qtype == "context_cloze":
        if BLANK_PACK not in stem:
            err(f"{tag} context_cloze 題幹需要提到 {BLANK_PACK}")
    elif qtype == "comprehension":
        ev = (q.get("evidence") or "").strip()
        if not ev:
            err(f"{tag} 閱讀題必須附原文證據 evidence")
        elif BLANK_PACK in ev:
            err(f"{tag} evidence 不能包含空格標記")
        elif re.sub(r"\s+", " ", ev) not in re.sub(r"\s+", " ", pack["passage"]):
            err(f"{tag} evidence 不是原文的一部分：{ev!r}")

    t = q.get("target")
    if t:
        _check_target(t, tag, d, err)


def _check_target(t, tag, d, err) -> None:
    res = d.lookup(t.get("lemma", ""))
    if not res.lemma:
        err(f"{tag} 目標詞 {t.get('lemma')} 在字典中查不到")
        return
    kind = t.get("kind")
    if kind == "sense":
        idx = t.get("sense_idx")
        if not isinstance(idx, int) or not 0 <= idx < len(res.lemma.senses):
            err(f"{tag} sense_idx {idx} 超出 {res.lemma.word} 的義項範圍（共 {len(res.lemma.senses)} 個）")
    elif kind == "edge":
        if t.get("edge_type") not in EDGE_TYPES or not t.get("edge_target"):
            err(f"{tag} edge 目標需要 edge_type（{EDGE_TYPES}）與 edge_target")
    else:
        err(f"{tag} target.kind 必須是 sense 或 edge")
    review = t.get("review") or {}
    if review.get("cloze", "").count(BLANK_STEM) != 1 or not review.get("answer"):
        err(f"{tag} target.review 需要含一個 {BLANK_STEM} 的 cloze 與 answer")
