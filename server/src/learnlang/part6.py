"""TOEIC Part 6 (#29): the model writes a complete email, Python picks the blanks and builds the choices.

The model cannot write real text-completion questions by itself (#27), so it only writes plain English:
the email, and three sentences that do not belong in it. Python takes out
  connector  However / Therefore / ... at the start of a sentence; wrong choices have another meaning
  form       a word whose family has other parts of speech; wrong choices come from the family
  verb       a verb after please / a modal, after be, or with "will"; wrong choices are its other forms
  sentence   a whole sentence; the model writes the wrong ones
Every blank must pass the blind check on its own; another candidate is tried when one fails.
"""

from __future__ import annotations

import logging
import re

from pydantic import BaseModel

from learnlang.part5 import _groups, family_of

log = logging.getLogger(__name__)

TRIES_PER_KIND = 3
EMAIL_TRIES = 3
NEGATIVE = re.compile(r"\b(?:not|no|never|cannot)\b|n't\b", re.I)
FUTURE = re.compile(r"\b(?:next|tomorrow|(?<!as )soon|upcoming|later this)\b", re.I)

# relation: (how the explanation names it, what the model is told, connectors)
CONNECTORS = {
    "contrast": ("語意轉折", "says something that contrasts with the sentence before it",
                 ("However", "Nevertheless", "On the other hand")),
    "result": ("因果關係，後句是前句的結果", "gives the result of the sentence before it",
               ("Therefore", "As a result", "Consequently")),
    "addition": ("補充同一方向的資訊", "adds one more benefit or detail to the sentence before it",
                 ("In addition", "Furthermore", "Moreover")),
    "example": ("舉例說明前句", "gives one example of what the sentence before it says",
                ("For example", "For instance")),
    "otherwise": ("後句是不照做的後果", "says what happens if the reader does not do what the sentence before it asks",
                  ("Otherwise",)),
}
WRONG_ONLY = {"instead": ("Instead",)}   # never the answer
# relations that often read well in the same place, so they never share a question
CLOSE = {"addition": {"example", "result"}, "example": {"addition", "result"}, "result": {"addition", "example"},
         "contrast": {"instead"}}

# what the wrong sentences talk about: varied, or the topic itself would give them away
OTHER_TOPICS = [("about parking", "park", "停車"), ("about a job opening", "job", "徵人"), ("about a new product", "product", "新產品"),
                ("about a customer survey", "survey", "顧客問卷"), ("about the history of the company", "history", "公司歷史"),
                ("about an award someone won", "award", "得獎"), ("about the cafeteria menu", "menu", "餐廳菜單"),
                ("about a manager's retirement", "retire", "主管退休"), ("about the weather last week", "weather", "上週天氣"),
                ("about last year's sales", "sales", "去年業績"), ("about the color of a brochure", "brochure", "手冊顏色"),
                ("about a hotel near the airport", "hotel", "機場附近的飯店"), ("about a training course", "training", "訓練課程"),
                ("about office furniture", "furniture", "辦公家具"), ("about a competitor's prices", "price", "對手的價格"),
                ("about a charity event", "charity", "公益活動")]

POS_ZH = {"n": "名詞", "v": "動詞", "a": "形容詞", "adv": "副詞"}
MODALS = "will|can|could|should|must|may|might|would|cannot"
BE = "is|are|was|were|be|been"
NOT_VERBS = {"be", "have", "do", "not", "also", "only", "then", "now"}
ABBREVIATION = re.compile(r"\b(?:Mr|Mrs|Ms|Dr|St|No|Inc|Ltd|Co|[ap]\.m|[A-Z])\.$")


class Email(BaseModel):
    s1: str
    s2: str
    s3: str
    s4: str
    s5: str
    s6: str
    s7: str
    s8: str
    s9: str
    s10: str


class WrongSentences(BaseModel):
    wrong1: str
    wrong2: str
    wrong3: str


def sentences(text: str) -> list[str]:
    out: list[str] = []
    for piece in re.split(r"(?<=[.!?])\s+", text.strip()):
        if out and ABBREVIATION.search(out[-1]):
            out[-1] += " " + piece
        elif piece:
            out.append(piece)
    return out


def _match_case(word: str, like: str) -> str:
    return word[0].upper() + word[1:] if like[0].isupper() else word


def _blank(sentence: str, start: int, end: int) -> str:
    return sentence[:start] + "[#]" + sentence[end:]


def connector_candidates(sents: list[str], rng) -> list[dict]:
    out = []
    for i, s in enumerate(sents):
        for relation, (label, _, words) in CONNECTORS.items():
            word = next((w for w in words if i and s.startswith(w + ",")), None)
            if not word:
                continue
            pools = {r: c[2] for r, c in CONNECTORS.items()} | WRONG_ONLY
            others = [r for r in pools if r != relation and r not in CLOSE.get(relation, ())]
            rng.shuffle(others)
            wrong = [rng.choice(pools[r]) for r in others[:3]]
            if len(wrong) == 3:
                out.append(dict(kind="connector", at=i, text=_blank(s, 0, len(word)), correct=word, wrong=wrong,
                                note=f"前後兩句的關係：{label}，所以用 {word}。"))
    return out


def form_candidates(sents: list[str], d, families: list[list[str]]) -> list[dict]:
    listed = {w for f in families for w in f}
    text = " ".join(sents).lower()
    out = []
    for i, s in enumerate(sents):
        tokens = list(re.finditer(r"[A-Za-z]+", s))
        for n, m in enumerate(tokens):
            word = m.group().lower()
            if not n or word not in listed or (m.group()[0].isupper()):
                continue
            groups = _groups(d, word)
            if len(groups) != 1 or groups & {"v"} or not groups <= set(POS_ZH):
                continue   # two parts of speech: the blank could not be explained with certainty
            family = family_of(word, families)
            if len(re.findall(rf"\b{word}\b", text)) > 1 or any(
                    t.group().lower() in family for t in tokens if t is not m):
                continue   # the email itself shows the answer
            after = s[m.end():]
            follows = tokens[n + 1].group() if re.match(r" [A-Za-z]", after) else ""
            if groups == {"n"} and "n" in _groups(d, d.lemma_of(follows) or follows or "-") and any(
                    "a" in _groups(d, w) for w in family):
                continue   # before another noun both fit: an expansion / expansive project
            wrong = [w for w in family if w != word and _groups(d, w) and not _groups(d, w) & groups]
            for verb in [w for w in wrong if "v" in _groups(d, w)]:
                forms = d.lookup(verb).lemma.forms
                # an -ed / -ing form can stand where an adjective or a noun does
                kinds = ("第三人稱單數", "過去式", "現在分詞") if groups == {"adv"} else ("第三人稱單數",)
                wrong += [forms[k].split(",")[0].strip() for k in kinds if forms.get(k)]
                if groups == {"n"}:
                    wrong.append("to " + verb)
            wrong = list(dict.fromkeys(w for w in wrong if w != word))[:3]
            if len(wrong) == 3:
                pos = POS_ZH[next(iter(groups))]
                out.append(dict(kind="form", at=i, text=_blank(s, *m.span()), correct=word, wrong=wrong,
                                note=f"從空格前後的字判斷，這裡需要{pos}，所以用 {word}。"))
    return out


def verb_candidates(sents: list[str], d) -> list[dict]:
    out = []

    def forms_of(word: str) -> tuple[str, dict] | None:
        base = (d.lemma_of(word) or word).lower()
        entry = d.lookup(base).lemma
        if not entry or base in NOT_VERBS or "v" not in _groups(d, base):
            return None
        forms = {k: v.split(",")[0].strip() for k, v in entry.forms.items()}
        return (base, forms) if {"過去分詞", "過去式", "現在分詞", "第三人稱單數"} <= set(forms) else None

    def add(pattern, i, s, span, correct, wrong, note):
        wrong = list(dict.fromkeys(w for w in wrong if w.lower() != correct.lower()))
        if len(wrong) >= 3:
            out.append(dict(kind="verb", pattern=pattern, at=i, text=_blank(s, *span), correct=correct, wrong=wrong[:3], note=note))

    for i, s in enumerate(sents):
        for m in re.finditer(rf"\b(please|{MODALS})( not)? ([a-z]+)\b", s, re.I):
            found = forms_of(m[3])
            if not found or found[0] != m[3]:
                continue
            base, f = found
            if m[1].lower() == "will" and not m[2]:
                # take out the whole verb: only a finite verb can complete the sentence
                wrong = [f["現在分詞"], f"to {base}", f"having {f['過去分詞']}"]
                note = f"這句話缺主要動詞，{'、'.join(wrong)} 都不能單獨當主要動詞，所以用 {m[0]}。"
                if FUTURE.search(s) and f["過去式"] != base:   # the sentence itself rules the past tense out
                    wrong[2] = f["過去式"]
                    note = (f"句子裡的 {FUTURE.search(s)[0]} 指未來，不能用過去式 {wrong[2]}；{wrong[0]}、{wrong[1]} "
                            f"不能單獨當主要動詞，所以用 {m[0]}。")
                add("will", i, s, (m.start(1), m.end(3)), m[0], wrong, note)
            else:
                why = "please 後面用原形動詞表示請求" if m[1].lower() == "please" else f"助動詞 {m[1]} 後面接原形動詞"
                add("base", i, s, m.span(3), base, [f["現在分詞"], f["第三人稱單數"], f["過去式"]
                                            if f["過去式"] != base else f"to {base}", f"to {base}"],
                    f"{why}，所以用 {base}。")
        for m in re.finditer(rf"\b({BE}) ([a-z]+)\b(?= (?:by|for|in|on|at|to|until|from|before|with)\b|[.,])", s, re.I):
            found = forms_of(m[2])
            # only a form that is nothing but the participle (not "be open", "be due")
            if found and found[1]["過去分詞"] == m[2] and m[2] != found[0] and (
                    "a" not in _groups(d, found[0])):   # the invoice is correct / corrected
                base, f = found
                wrong = [base, f["第三人稱單數"], f"having {m[2]}"]
                add("passive", i, s, m.span(2), m[2], wrong, f"主詞是接受動作的一方，{m[1]} 後面接過去分詞 {m[2]} 表示被動。")
    return out


def order_candidates(sents: list[str], d, families, rng) -> dict[str, list[dict]]:
    found = {"connector": connector_candidates(sents, rng), "form": form_candidates(sents, d, families),
             "verb": verb_candidates(sents, d)}
    for options in found.values():
        rng.shuffle(options)
    return found


def _with(sents: list[str], replaced: dict[int, str]) -> list[str]:
    return [replaced.get(i, s) for i, s in enumerate(sents)]


def layout(sents: list[str]) -> str:
    """Three short paragraphs, like the real test."""
    a, b = max(1, len(sents) // 3), max(2, 2 * len(sents) // 3)
    return "\n".join(" ".join(p) for p in (sents[:a], sents[a:b], sents[b:]) if p)


def question(blank: dict, rng) -> dict:
    options = [blank["correct"], *blank["wrong"]]
    if blank["kind"] != "sentence" and blank["text"].startswith("[#]"):
        options = [_match_case(o, blank["correct"]) for o in options]
    correct = options[0]
    rng.shuffle(options)
    return dict(text="[#]", choices=options, key="ABCD"[options.index(correct)], note=blank["note"])


def assemble(sents: list[str], blanks: list[tuple[dict, dict]], title: str) -> dict:
    blanks = sorted(blanks, key=lambda b: b[0]["at"])
    replaced, questions = {}, []
    for n, (blank, q) in enumerate(blanks, 1):
        replaced[blank["at"]] = blank["text"].replace("[#]", f"[{n}]")
        questions.append(dict(q, text=f"[{n}]"))
    return dict(part=6, passage=layout(_with(sents, replaced)), title=title, questions=questions)


def _overlap(a: str, b: str) -> float:
    """Share of a's longer words that b has too: a near copy of the answer differs only in a detail
    (Monday / Tuesday) that nothing in the email settles."""
    x, y = ({w for w in re.findall(r"[a-z]+", t.lower()) if len(w) > 3} for t in (a, b))
    return len(x & y) / max(1, len(x))


def wrong_sentences(ask, sents: list[str], at: int, rng) -> dict | None:
    """The blank that takes a whole sentence; None when the model's wrong sentences are unusable."""
    text = " ".join(sents).lower()
    topics = rng.sample([t for t in OTHER_TOPICS if t[1] not in text], 3)
    gap = " ".join(_with(sents, {at: "[...]"}))
    out = ask(WrongSentences,
              f"{gap}\nThe missing sentence is: {sents[at]}\n"
              "Write three wrong choices for a test. Each is one correct English sentence of 8 to 16 words in the same "
              "business tone, and repeats one word from the email, but is about a different matter that has nothing "
              f"to do with the sentences around the gap: wrong1 {topics[0][0]}, wrong2 {topics[1][0]}, wrong3 {topics[2][0]}. Do not write the opposite of the missing sentence. Do not use not, no or never. English only.")
    wrong = [w.strip() for w in out.model_dump().values()]
    if any(len(sentences(w)) != 1 or not 5 <= len(w.split()) <= 22 or not w.endswith((".", "!")) or w in sents
           or NEGATIVE.search(w) or _overlap(w, sents[at]) > 0.5 for w in wrong):
        return None
    return dict(kind="sentence", at=at, text="[#]", correct=sents[at], wrong=wrong, 
                note=f"另外三句談的是{'、'.join(t[2] for t in topics)}，和空格前後的內容無關；只有這一句接得上前後文。")


def write_email(ask, scene_en: str, relation: str, word: str, target: str | None) -> list[str]:
    for left in reversed(range(EMAIL_TRIES)):
        try:
            return _write_email(ask, scene_en, relation, word, target)
        except ValueError as e:
            if not left or str(e) == "time limit":
                raise
            log.info("part6 email rejected: %s", e)


def _write_email(ask, scene_en: str, relation: str, word: str, target: str | None) -> list[str]:
    _, meaning, _ = CONNECTORS[relation]
    out = ask(Email,
              f"Write one complete business email or notice of 10 sentences, 110 to 150 words. Setting: {scene_en}. "
              "Exactly one sentence per field, 12 to 20 words each, and every sentence follows from the one before. "
              f'Sentence s4 must start with "{word}," and {meaning}. '
              + (f'Use the word "{target}" once. ' if target else "")
              + 'Include one polite request with "please" and one sentence with "will". '
              "English only. No greeting, no signature, no placeholders, no blanks.")
    sents = [re.sub(r"\s+", " ", s).strip() for s in out.model_dump().values()]
    text = " ".join(sents)
    if any(len(sentences(s)) != 1 or s[-1:] not in ".!?" for s in sents):
        raise ValueError("expected one sentence per field")
    if not 85 <= len(text.split()) <= 180:
        raise ValueError(f"{len(text.split())} words")
    if len({s.split()[0] for s in sents if s.split()[0].endswith(",")}) < sum(s.split()[0].endswith(",") for s in sents):
        raise ValueError("the same connector twice")
    if re.search(r"[\[\]_|]|[一-鿿]", text):
        raise ValueError("invalid email")
    return sents


def generate(ask, blind, scene, rng, d, families) -> dict:
    """ask(cls, prompt) → model; blind(item, q) raises ValueError when the question fails the check."""
    relation = rng.choice(list(CONNECTORS))
    useful = [w for f in families for w in f if form_candidates([f"The x {w} y."], d, families)]
    sents = write_email(ask, scene.en, relation, rng.choice(CONNECTORS[relation][2]),
                        rng.choice(useful) if useful else None)
    found = order_candidates(sents, d, families, rng)
    chosen: list[tuple[dict, dict]] = []

    def attempt(blank: dict) -> bool:
        q = question(blank, rng)
        one = dict(part=6, passage=layout(_with(sents, {blank["at"]: blank["text"].replace("[#]", "[1]")})))
        try:
            blind(one, dict(q, text="[1]"))
        except ValueError as e:
            if str(e) != "blind check":
                raise
            log.info("part6 %s failed the blind check: %s | %s", blank["kind"], blank["text"], q["choices"])
            return False
        chosen.append((blank, q))
        return True

    def take(kind: str) -> bool:
        tried = 0
        while found[kind] and tried < TRIES_PER_KIND:
            blank = found[kind].pop()
            if blank["at"] in {b["at"] for b, _ in chosen} or (
                    blank.get("pattern") and blank["pattern"] in {b.get("pattern") for b, _ in chosen}):
                continue
            tried += 1
            if attempt(blank):
                return True
        return False

    if not take("connector"):
        # a connector the check could not confirm may not fit, so it does not stay in the email either
        names = "|".join(w for _, _, words in CONNECTORS.values() for w in words)
        # without "Otherwise" its sentence would say the opposite
        sents = [x for x in sents if not x.startswith("Otherwise,")]
        sents = [re.sub(rf"^(?:{names}), (\w)", lambda m: m[1].upper(), s) for s in sents]
        found = order_candidates(sents, d, families, rng)
        found["connector"] = []
    for kind in ("form", "verb"):
        take(kind)
    # not the last sentence, nor one a connector refers to: both neighbours must show what is missing
    taken = {b["at"] for b, _ in chosen}
    near = {b["at"] - 1 for b, _ in chosen if b["kind"] == "connector"}
    places = [i for i in range(1, len(sents) - 1) if i not in taken | near
              and not re.match(r"[A-Z][a-z ]+, ", sents[i])]   # an opening connector would mark the answer
    rng.shuffle(places)
    for at in places[:2]:
        blank = wrong_sentences(ask, sents, at, rng)
        if blank and attempt(blank):
            break
    while len(chosen) < 4 and (take("verb") or take("form")):
        pass
    if len(chosen) < 4 or len({b["kind"] for b, _ in chosen}) < 2:
        raise ValueError("not enough good blanks")
    return assemble(sents, chosen[:4], scene.zh)
