"""Review queue and immutable releases for Parts 2, 3, 4, 6 and 7."""
import json
import random
import re
import subprocess
import tempfile
import wave
from datetime import date
from hashlib import sha256
from pathlib import Path

from pydantic import BaseModel

from learnlang import db, part6
from learnlang.config import get_settings
from learnlang.dictionary import Dictionary
from learnlang.ollama import OllamaError
from learnlang.part5 import load_families

PARTS = (2, 3, 4, 6, 7)
SETS_PER_NIGHT = 3    # #27: new sets a part may publish in one night
TRIES_PER_NIGHT = 6   # attempts a part may make in one night
NIGHT_SECONDS = 2400  # time for sets a night; the rest of the night goes to Part 5, passages and translations


class Script(BaseModel):
    text: str


class Dialogue(BaseModel):
    a1: str
    b1: str
    a2: str
    b2: str
    a3: str
    b3: str


class Quiz(BaseModel):
    question: str
    correct: str
    wrong1: str
    wrong2: str
    wrong3: str


class Explanation(BaseModel):
    explanation: str


class Pick(BaseModel):
    answer: str


def validate(item):
    part = item["part"]
    passage = item["passage"]
    if part not in PARTS or not re.search("[A-Za-z]", passage) or len(passage) > 2200:
        raise ValueError("invalid passage")
    if re.search(r"[\u4e00-\u9fff]|\[\[|[|]", passage):
        raise ValueError("invalid English")
    if part == 3 and (not 4 <= len(passage.splitlines()) <= 10 or any(not t.strip() for t in passage.splitlines())):
        raise ValueError("expected alternating dialogue")
    if part == 6 and re.findall(r"\[\d+\]", passage) != ["[1]", "[2]", "[3]", "[4]"]:
        raise ValueError("expected four numbered blanks")
    if len(item["questions"]) != {2:1, 6:4}.get(part, 3):
        raise ValueError("question count")
    seen = set()
    answers = set()
    for i, q in enumerate(item["questions"], 1):
        choices = q["choices"]
        count = 3 if part == 2 else 4
        if len(choices) != count or len({s.strip().casefold() for s in choices}) != count:
            raise ValueError("duplicate choices")
        if any(not s.strip() or len(s)>250 or re.search(r"[\u4e00-\u9fff]|option [0-9]", s, re.I) for s in choices):
            raise ValueError("invalid choice")
        if q["key"] not in list("ABCD"[:count]) or not re.search(r"[\u4e00-\u9fff]", q["note"]):
            raise ValueError("answer or explanation")
        if re.search(r"[\u4e00-\u9fff]", q["text"]) or not q["text"] or q["text"] in seen or (part == 6 and q["text"] != f"[{i}]"):
            raise ValueError("invalid question")
        seen.add(q["text"])
        answer = choices["ABCD".index(q["key"])].strip().casefold().rstrip(".")
        if part in (3,4,7) and answer in answers:
            raise ValueError("repeated answer")
        answers.add(answer)
    if part in (3,4,7):
        for i, q in enumerate(item["questions"]):
            answer = q["choices"]["ABCD".index(q["key"])].strip().rstrip(".")
            if re.fullmatch(r"[$]?\d+(?:[.:]\d+)?%?", answer):
                for j, other in enumerate(item["questions"]):
                    if i != j and any(re.search(r"(?<!\w)" + re.escape(answer) + r"(?!\w)", s)
                                      for s in [other["text"], *other["choices"]]):
                        raise ValueError("numeric clue in another question")


def _asker(llm, rng, expired):
    def ask(cls, prompt):
        if expired():
            raise ValueError("time limit")
        return llm.ask(cls, "Create original TOEIC practice. Return exactly the requested fields.",
                       prompt, 0.5 if cls != Pick else 0, seed=rng.randrange(1000000), retries=0)
    return ask


def blind_check(ask, item, q):
    """The model answers the question again with the choices in two orders; both must give the key."""
    for options in (q["choices"], q["choices"][::-1]):
        listing = "\n".join(f"{k}. {v}" for k,v in zip("ABCD", options))
        context = "" if item["part"] == 2 else item["passage"]
        text = f"Which choice belongs in blank {q['text']}?" if item["part"] == 6 else q["text"]
        pick = ask(Pick, f"Answer with just A, B, C, D or X if ambiguous. Choose the best response.\n{context}\n{text}\n{listing}")
        if pick.answer.strip() != "ABCD"[options.index(q["choices"]["ABCD".index(q["key"])])]:
            raise ValueError("blind check")


def generate_part6(ask, scene, rng):
    """The model writes the email; part6.py takes out the blanks and builds the choices (#29)."""
    item = part6.generate(ask, lambda one, q: blind_check(ask, one, q), scene, rng,
                          Dictionary(get_settings().dict_en_path), load_families())
    validate(item)
    return item


def generate(llm, part, scene, rng, expired):
    ask = _asker(llm, rng, expired)
    if part == 6:
        return generate_part6(ask, scene, rng)

    task = {
        2: "One natural spoken question of 6 to 14 words asking when or where. Only that single question.",
        3: "A 65-word workplace dialogue. Six alternating lines, one per turn. No speaker labels.",
        4: "One 70-word spoken announcement with a reason, a change and a requested action.",
        7: "A 110-word business notice with explicit details including dates and an instruction."
    }[part]
    intro = f"English only. Setting: {scene.en}. {task} No placeholders."
    if part == 3:
        turns = ask(Dialogue, intro + " A speaks first. B replies. One turn per field.")
        text = "\n".join(t.strip() for t in turns.model_dump().values())
    else:
        text = ask(Script, intro).text.strip()
    if part == 2 and (len(text.split()) > 16 or not text.endswith("?")):
        raise ValueError("not a short question")
    qs = []
    if part == 2:
        # Keep the response roles fixed so the model cannot make multiple equivalent replies.
        if not re.match(r"^(When|Where) (will|does|did|is|are|do|can|should) ", text):
            raise ValueError("unsupported question")
        when = text.startswith("When ")
        answer = rng.choice(["On Friday morning.", "At three this afternoon."] if when else
                            ["In the main conference room.", "At the downtown office."])
        opts = [answer, "In the reception area." if when else "On Monday morning.", "About twenty people."]
        rng.shuffle(opts)
        qs.append(dict(text=text, choices=opts, key="ABC"[opts.index(answer)],
                       note="When 詢問時間，選表示時間的回應。" if when else "Where 詢問地點，選表示地點的回應。"))
    for i in range(0 if part == 2 else 3):
        focus = "ask about " + ["the main purpose", "a specific detail", "a required or planned action"][i]
        previous = [q["text"] for q in qs]
        out = ask(Quiz, f"{text}\n{focus}. Do not repeat these questions: {previous}. "
                  "One correct answer. Other choices clearly wrong. "
                  "Write all fields in English only, no letters or numbering.")
        opts = [out.correct, out.wrong1, out.wrong2, out.wrong3]
        rng.shuffle(opts)
        qs.append(dict(text=out.question.strip(), choices=opts, key="ABCD"[opts.index(out.correct)], note="待審"))
    item = dict(part=part, passage=text, title=scene.zh, questions=qs)
    validate(item)
    for q in qs:
        blind_check(ask, item, q)
        if part == 2:
            continue
        correct = q["choices"]["ABCD".index(q["key"])]
        q["note"] = ask(Explanation, f"{text}\n{q['text']}\nAnswer: {correct}\n"
                         "用台灣繁體中文簡短解釋判斷線索，不要使用選項代號。").explanation
    validate(item)
    return item


def _token(item):
    return sha256(item["passage"].lower().encode()).hexdigest()[:24]


def stage(conn, profile, item, model):
    validate(item)
    token = _token(item)
    if conn.execute("SELECT 1 FROM settings WHERE key=?", (f"resolved:{profile}:{token}",)).fetchone():
        return False
    key = f"candidate:{profile}:set{item['part']}:{token}"
    value = json.dumps(dict(model=model, exercise=item), ensure_ascii=False)
    return conn.execute("INSERT OR IGNORE INTO settings(key,value_json,updated_at) VALUES(?,?,?)",
                        (key, value, db.now_iso())).rowcount == 1


AUDIO_ERRORS = (ValueError, OSError, subprocess.SubprocessError, wave.Error)


def refill(conn, profile, llm, rng, expired, directory):
    """Night run for Parts 2-7 sets (#27): take turns between parts, up to TRIES_PER_NIGHT attempts and
    SETS_PER_NIGHT published sets per part. A set that passes every check is published straight away."""
    today = date.today()

    def outcomes(part):
        return [json.loads(r[0]) for r in conn.execute(
            "SELECT value_json FROM settings WHERE key GLOB ?", (f"refill:{profile.id}:{today}:{part}*",))]

    for _ in range(TRIES_PER_NIGHT):
        for part in PARTS:
            if expired():
                return
            done = outcomes(part)
            if len(done) >= TRIES_PER_NIGHT or done.count("published") >= SETS_PER_NIGHT:
                continue
            try:
                item = generate(llm, part, rng.choice(profile.scenes), rng, expired)
                outcome = "published" if publish_checked(conn, profile.id, item, directory, llm.model) else "duplicate"
            except OllamaError:
                outcome = "invalid"
            except ValueError as e:
                if str(e) == "time limit":
                    return
                outcome = "blind" if str(e) == "blind check" else "invalid"
            except AUDIO_ERRORS:
                outcome = "audio"
            with conn:
                conn.execute("INSERT INTO settings(key,value_json,updated_at) VALUES (?,?,?)",
                             (f"refill:{profile.id}:{today}:{part}:{len(done):02d}", json.dumps(outcome), db.now_iso()))


def synthesize(item, path: Path):
    part = item["part"]
    lines = item["passage"].splitlines() if part == 3 else [item["passage"]]
    if part == 2:
        lines += [f"{k}. {v}" for k,v in zip("ABC", item["questions"][0]["choices"])]
    path.parent.mkdir(exist_ok=True, parents=True)
    with tempfile.TemporaryDirectory(dir=path.parent) as work:
        result = Path(work)/"full.wav"
        with wave.open(str(result), "wb") as dst:
            dst.setparams((1,2,22050,0,"NONE","not compressed"))
            for j, line in enumerate(lines):
                voice = "Daniel" if (j%2 == 0 if part == 3 else j == 0) else "Samantha"
                segment = Path(work)/f"{j}.wav"
                subprocess.run(["/usr/bin/say","-v",voice,"-r","150","--file-format=WAVE",
                                "--data-format=LEI16@22050","-o",str(segment)], input=line, text=True,
                               check=True, timeout=35)
                with wave.open(str(segment)) as src:
                    if src.getparams()[:3] != (1,2,22050) or src.getnframes() < 5000:
                        raise ValueError("audio failed")
                    data = src.readframes(src.getnframes())
                    if not any(data):
                        raise ValueError("silent")
                    dst.writeframes(data+bytes(21000))
        result.replace(path)


def releases(conn, profile):
    return [json.loads(r[0]) for r in conn.execute(
        "SELECT value_json FROM settings WHERE key GLOB ? ORDER BY key", (f"release:{profile}:*",))]


def quality(conn, profile):
    pending = conn.execute("SELECT count(*) FROM settings WHERE key GLOB ?", (f"candidate:{profile}:*",)).fetchone()[0]
    outcomes = [json.loads(r[0]) for r in conn.execute(
        "SELECT value_json FROM settings WHERE key GLOB ?", (f"resolved:{profile}:*",))]
    recent = [json.loads(r[0]) for r in conn.execute(
        "SELECT value_json FROM settings WHERE key GLOB ?", (f"refill:{profile}:{date.today()}:*",))]
    released = conn.execute("""SELECT COUNT(*) FROM settings WHERE key GLOB ? AND value_json='true'
                               AND datetime(updated_at) >= datetime('now','-24 hours')""",
                            (f"resolved:{profile}:*",)).fetchone()[0]
    return dict(dayReleased=released, pending=pending, published=outcomes.count(True), rejected=outcomes.count(False),
                tried=len(recent), failed=recent.count("invalid")+recent.count("duplicate"), blind=recent.count("blind"))


def publish(conn, profile, item, directory, source):
    validate(item)
    ident = 100 + len(releases(conn, profile))
    if item["part"] < 5:
        synthesize(item, directory / f"{ident}.wav")
    key = f"release:{profile}:{ident:08d}"
    conn.execute("INSERT INTO settings(key,value_json,updated_at) VALUES(?,?,?)",
                 (key,json.dumps(dict(item,id=ident,source=source),ensure_ascii=False),db.now_iso()))


def publish_checked(conn, profile, item, directory, model):
    """Publish a set that passed every automatic check, without waiting for review (#27).
    False when the same passage was published or turned down before."""
    validate(item)
    token = _token(item)
    if conn.execute("SELECT 1 FROM settings WHERE key=?", (f"resolved:{profile}:{token}",)).fetchone():
        return False
    with conn:
        conn.execute("INSERT INTO settings(key,value_json,updated_at) VALUES (?,?,?)",
                     (f"resolved:{profile}:{token}", "true", db.now_iso()))
        publish(conn, profile, item, directory, model)
    return True


def publish_staged(conn, profile, llm, rng, expired, directory):
    """Drafts staged for review before #27: check them again (format and the blind check),
    publish the ones that pass and turn down the rest. Returns (published, rejected)."""
    ask = _asker(llm, rng, expired)
    published = rejected = 0
    for key, raw in conn.execute("SELECT key,value_json FROM settings WHERE key GLOB ? ORDER BY key",
                                 (f"candidate:{profile}:set*",)).fetchall():
        if expired():
            break
        candidate = json.loads(raw)
        item = candidate["exercise"]
        try:
            validate(item)
            for q in item["questions"]:
                blind_check(ask, item, q)
            ok = True
        except ValueError as e:
            if str(e) == "time limit":
                break
            ok = False
        except OllamaError:
            break
        try:
            with conn:
                if not conn.execute("DELETE FROM settings WHERE key=? AND value_json=?", (key, raw)).rowcount:
                    continue
                token = key.split(":")[-1]
                seen = conn.execute("SELECT 1 FROM settings WHERE key=?", (f"resolved:{profile}:{token}",)).fetchone()
                conn.execute("INSERT OR REPLACE INTO settings(key,value_json,updated_at) VALUES (?,?,?)",
                             (f"resolved:{profile}:{token}", json.dumps(ok and not seen), db.now_iso()))
                if ok and not seen:
                    publish(conn, profile, item, directory, candidate["model"])
        except AUDIO_ERRORS:
            continue  # no audio this time: the draft stays and is tried again next night
        published += ok and not seen
        rejected += not (ok and not seen)
    return published, rejected

