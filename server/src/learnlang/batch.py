"""Nightly batch: decide whether to run, plan which words to use, generate packs, record the run.

launchd calls `scripts/run_batch.py` every 15 minutes. It only does real work when
  · there is a pending "generate tonight" request (the phone button) and the Mac has free memory, or
  · it is night (02:00–06:00), packs are running low and no batch has produced packs today.
"""

from __future__ import annotations

from collections.abc import Callable

import dataclasses
import json
import logging
import random
import re
import sqlite3
import subprocess
import time
from collections import Counter
from dataclasses import dataclass
from datetime import datetime, timezone
from datetime import time as dtime

from learnlang import db, enrich, reading_zh, repo, stock
from learnlang.dictionary import Dictionary
from learnlang import part5 as part5_mod
from learnlang import part5_topics
from learnlang.generator import Generator, PackRejected, Plan
from learnlang.part5 import Part5Generator
from learnlang.ollama import Ollama, OllamaError
from learnlang.levels import DEFAULT_LEVEL, shift
from learnlang.profiles import Profile

log = logging.getLogger(__name__)

NIGHT_START = dtime(2, 0)
NIGHT_END = dtime(6, 30)      # a night run always stops here, so the Mac is free in the morning
NIGHT_BUDGET_S = 270 * 60
DAY_BUDGET_S = 90 * 60        # a run started before bed (button + free memory) stops after this
MAX_PER_RUN = 200      # "generate tonight" = as many as fit in the time; time is the real limit
ENRICH_PER_RUN = 40  # about 15 s each
MIN_FREE_PCT = 35  # 7B needs ~5.5 GB; with Android Studio + emulator open the Mac sits around 39 %


@dataclass
class Decision:
    run: bool
    count: int
    reason: str


def in_night(now: datetime) -> bool:
    return NIGHT_START <= now.time() < NIGHT_END


def budget_seconds(now: datetime) -> float:
    """How long a run started now may take."""
    if in_night(now):
        end = now.replace(hour=NIGHT_END.hour, minute=NIGHT_END.minute, second=0, microsecond=0)
        return max(0.0, min(NIGHT_BUDGET_S, (end - now).total_seconds()))
    return DAY_BUDGET_S


def free_memory_pct() -> int | None:
    try:
        out = subprocess.run(["memory_pressure"], capture_output=True, text=True, timeout=20).stdout
        m = re.search(r"free percentage:\s*(\d+)%", out)
        return int(m.group(1)) if m else None
    except (OSError, subprocess.TimeoutExpired):
        return None


def pending_jobs(conn: sqlite3.Connection) -> list[sqlite3.Row]:
    return conn.execute("SELECT * FROM job_requests WHERE status = 'pending' ORDER BY id").fetchall()


def decide(conn: sqlite3.Connection, now: datetime, free_pct: int | None, force: bool = False,
           count: int | None = None, profile_id: str = "en-toeic") -> Decision:
    """Every night (02:00–06:30) fill the question stock up to the cap and grow the word web.
    The "generate tonight" button can start earlier (before bed) when the Mac has free memory."""
    jobs = pending_jobs(conn)
    room = stock.room(conn, profile_id)          # None = no cap
    need_packs = room is None or room >= 3      # a pack has 3 questions
    need_part5 = _part5_room(conn, profile_id) > 0
    packs = MAX_PER_RUN if need_packs else 0
    unenriched = len(enrich.words_to_enrich(conn, 1))
    untranslated = (len(part5_mod.untranslated(conn, 1)) + len(part5_mod.drafts(conn, 1))
                    + len(reading_zh.queued(conn, 1)))
    night = in_night(now)
    memory_ok = free_pct is not None and free_pct >= MIN_FREE_PCT

    if force:
        return Decision(True, count if count is not None else 1, "手動強制執行")
    if not need_packs and not need_part5 and not unenriched and not untranslated:
        return Decision(False, 0, "題庫已達上限，關係字也補完了")
    if night:
        what = "補題到上限" if need_packs or need_part5 else "題庫已滿，只補關係字"
        return Decision(True, packs, f"夜間時段：{what}（到 06:30 為止）")
    if jobs:
        first = min(j["requested_at"] for j in jobs)
        if conn.execute("SELECT 1 FROM batch_runs WHERE started_at >= ?", (first,)).fetchone():
            return Decision(False, 0, "睡前已先出一輪，剩下的 02:00 繼續")
        if memory_ok:
            return Decision(True, packs, f"有出題請求，記憶體剩 {free_pct}%，先出 {DAY_BUDGET_S // 60} 分鐘")
        return Decision(False, 0, f"有出題請求，但記憶體只剩 {free_pct}%，等到 02:00")
    return Decision(False, 0, "不在夜間時段")


def plan_packs(conn: sqlite3.Connection, d: Dictionary, profile: Profile, n: int, rng: random.Random) -> list[Plan]:
    if n <= 0:
        return []
    used = {r[0].lower() for r in conn.execute("SELECT core_word FROM packs WHERE core_word IS NOT NULL")}

    # 1. words the user looked up while reading (reading feeds the word web)
    cores = [r["lemma"] for r in conn.execute(
        """SELECT DISTINCT w.lemma FROM lookups l JOIN words w ON w.id = l.word_id
           WHERE l.status = 'done' AND w.status = 'learning' ORDER BY l.id DESC""")]
    used |= {r[0].lower() for r in conn.execute("SELECT lemma FROM words WHERE status = 'known'")}
    # 2. dictionary words at the user's level and one above (i+1: hard enough to learn something)
    level = (repo.get_level(conn, profile.id) or {}).get("level", DEFAULT_LEVEL)
    targets = (level, shift(level, 1))
    cores += [r["word"] for r in d.conn.execute(
        """SELECT word FROM entries
           WHERE level IN (?, ?) AND frq > 0 AND lemma IS NULL
             AND length(word) >= 4 AND word NOT GLOB '*[^a-z]*' AND def_zh IS NOT NULL
           ORDER BY random() LIMIT 200""", targets)]
    picked: list[str] = []
    for w in cores:
        if w.lower() not in used and w.lower() not in {p.lower() for p in picked}:
            picked.append(w)
        if len(picked) == n:
            break

    # review words: weakest first, then other known words
    weak = [r["lemma"] for r in conn.execute(
        """SELECT w.lemma, MAX(r.lapses) AS lapses, MIN(r.due_at) AS due FROM review_items r
           JOIN words w ON w.id = r.word_id WHERE w.status = 'learning'
           GROUP BY w.id ORDER BY lapses DESC, due""")]
    others = [r["lemma"] for r in conn.execute("SELECT lemma FROM words ORDER BY random() LIMIT 30")]
    pool = list(dict.fromkeys(weak + others))

    plans = []
    for i, core in enumerate(picked):
        review = [w for w in pool if w.lower() != core.lower()]
        start = (i * 2) % max(len(review), 1)
        chosen = (review[start:] + review[:start])[:3]
        plans.append(Plan(
            core=core, review=chosen,
            genre=profile.genres[(i + rng.randrange(3)) % len(profile.genres)],
            scene=rng.choice(profile.scenes),
            seed=rng.randint(1, 1_000_000),
            level=level,
        ))
    return plans


def stage(conn, profile, model, pack):
    """Keep unreviewed text out of delivery, dictionary and review tables."""
    kind = "part5" if pack["genre"] == "part5" else "reading"
    key = f"candidate:{profile.id}:{kind}:{pack['slug']}"
    payload = json.dumps({"model": model, "pack": pack}, ensure_ascii=False)
    conn.execute("INSERT INTO settings(key,value_json,updated_at) VALUES (?,?,?)", (key, payload, db.now_iso()))


VET_PER_RUN = 400          # old Part 5 drafts checked per night (about 3 s each)
TRANSLATE_PER_RUN = 300   # about 3 s each with the 7B model
PART5_NO_CAP_PLANS = 400   # "no cap": plan this many a night; the time budget stops earlier anyway


def _part5_room(conn: sqlite3.Connection, profile_id: str) -> int:
    """Part 5 questions to make tonight. stock.room() is None when there is no cap (not zero)."""
    room = stock.room(conn, profile_id, part5=True)
    return PART5_NO_CAP_PLANS if room is None else room


def run(conn: sqlite3.Connection, d: Dictionary, profile: Profile, llm: Ollama, count: int,
        rng: random.Random | None = None, budget_s: float = DAY_BUDGET_S, finish_jobs: bool = True,
        stop: Callable[[], bool] | None = None) -> dict:
    """Relations first (cheap), then packs until count or the time budget runs out.
    finish_jobs=False keeps "generate tonight" requests pending when time ran out (pre-bed run → 02:00).
    stop() is the stop button (#18): checked between items, so the item in progress is finished first."""
    rng = rng or random.Random()
    started = db.now_iso()
    run_id = conn.execute("INSERT INTO batch_runs (started_at) VALUES (?)", (started,)).lastrowid
    conn.commit()
    produced, rejected, notes = 0, 0, []
    relations, enriched_words = 0, 0
    p5_made, p5_rejected = 0, 0
    translated = 0
    vetted, dropped = 0, 0
    t0 = time.monotonic()
    stopped = False

    def out_of_time() -> bool:
        nonlocal stopped
        if stop is not None and not stopped and stop():
            stopped = True
            notes.append("按了停止，已停止出題")
        return stopped or time.monotonic() - t0 > budget_s
    hit_limit = False
    gen = Generator(llm, d, profile, rng)
    try:
        for word_id in enrich.words_to_enrich(conn, ENRICH_PER_RUN):
            if out_of_time():
                break
            with conn:
                relations += enrich.enrich_word(conn, d, llm, word_id, seed=rng.randint(1, 1_000_000))
            enriched_words += 1
        if enriched_words:
            log.info("relations: %d words, %d new relations", enriched_words, relations)

        # Part 5 drafts made before automatic publishing (#14): the same checks as new items, then publish
        vet_until = time.monotonic() + budget_s * 0.25
        families = part5_mod.load_families(profile.id)
        for key, model, pack in part5_mod.drafts(conn, VET_PER_RUN):
            if time.monotonic() > vet_until or out_of_time():
                break
            reason = part5_mod.vet(llm, pack, families, d)
            with conn:
                conn.execute("DELETE FROM settings WHERE key = ?", (key,))
            if reason is None:
                try:
                    with conn:   # its own transaction: a duplicate rolls back the whole pack
                        repo.insert_pack(conn, d, profile.id, "en", pack, source="llm", model=model)
                    vetted += 1
                except sqlite3.IntegrityError:   # the same question is already published
                    dropped += 1
            else:
                dropped += 1
                log.info("draft dropped (%s): %s", reason, pack["questions"][0]["stem"])
        if vetted or dropped:
            log.info("part5 drafts: %d published, %d dropped", vetted, dropped)

        # Chinese for questions made before translations existed (#11): at most a fifth of the night
        tr_until = time.monotonic() + budget_s * 0.2
        for kind, ref, q in part5_mod.untranslated(conn, TRANSLATE_PER_RUN):
            if time.monotonic() > tr_until or out_of_time():
                break
            text = part5_mod.translate(llm, part5_mod.full_sentence(q))
            with conn:
                part5_mod.save_translation(conn, kind, ref, text)
            translated += 1
        # Part 6/7 answer pages (#25): what phones asked for, in the same fifth of the night
        translated += reading_zh.translate_queued(conn, llm, TRANSLATE_PER_RUN, d=d,
                                                  until=lambda: time.monotonic() > tr_until or out_of_time())
        if translated:
            log.info("translations: %d", translated)

        part5_topics.relabel(conn, d)   # drafts published above still carry the broad titles

        # Part 5 next: fast single sentences; leave 40 % of the time for reading packs when they need filling
        p5_room = _part5_room(conn, profile.id)
        if p5_room > 0:
            packs_need = count > 0 and (stock.room(conn, profile.id) is None or stock.room(conn, profile.id) >= 3)
            p5_until = t0 + budget_s * (0.6 if packs_need else 1.0)
            p5 = Part5Generator(llm, d, profile, rng)
            p5_plans = plan_packs(conn, d, profile, p5_room, rng)
            if p5.families:   # core words from the TOEIC list, not random dictionary words
                cores = part5_mod.pick_cores(p5.families, len(p5_plans), part5_mod.used_cores(conn), rng,
                                             part5_mod.looked_up(conn) + repo.words_without_card(conn))
                p5_plans = [dataclasses.replace(pl, core=c) for pl, c in zip(p5_plans, cores)]
            have, tried = part5_topics.waiting(conn, profile.id), Counter()
            weight, topic = part5_topics.weights(conn, profile.id), None
            while p5_plans:
                if time.monotonic() > p5_until or out_of_time() or _part5_room(conn, profile.id) <= 0:
                    break
                topic = part5_topics.next_topic(have, tried, weight, topic)   # the scarcest topic first (#31)
                tried[topic] += 1
                t = time.monotonic()
                try:
                    item = p5.make(topic, p5_plans)
                    # passed the automatic checks (blind solve, single answer, length, leaks): publish (#14)
                    with conn:
                        repo.insert_pack(conn, d, profile.id, "en", item, source="llm", model=llm.model)
                    p5_made += 1
                    if item["title"] != topic:   # it came out as another topic: count it there as well
                        have[item["title"]] += 1
                    log.info("part5 ok: %s → %s (%.0fs)", topic, item["title"], time.monotonic() - t)
                except (PackRejected, OllamaError, sqlite3.IntegrityError) as e:  # Integrity: duplicate question
                    p5_rejected += 1
                    log.info("part5 rejected: %s — %s (%.0fs)", topic, e, time.monotonic() - t)
            log.info("part5: %d made, %d rejected", p5_made, p5_rejected)

        for plan in plan_packs(conn, d, profile, count, rng):
            if out_of_time():
                hit_limit = True
                if not stopped:
                    notes.append(f"到了 {budget_s / 60:.0f} 分鐘上限，停止出題")
                break
            left = stock.room(conn, profile.id)
            if left is not None and left < 3:
                notes.append("題庫已達上限，停止出題")
                break
            t = time.monotonic()
            try:
                pack = gen.generate(plan)
                with conn:
                    stage(conn, profile, llm.model, pack)
                produced += 1
                log.info("pack ok: %s (%s, %.0fs)", plan.core, pack["slug"], time.monotonic() - t)
            except (PackRejected, OllamaError, sqlite3.IntegrityError) as e:  # Integrity: duplicate question
                rejected += 1
                notes.append(f"{plan.core}: {str(e)[:120]}")
                log.info("pack rejected: %s — %s (%.0fs)", plan.core, e, time.monotonic() - t)
    finally:
        with conn:   # cards whose sentence was taken down get one from a good question (#34)
            refreshed = repo.refresh_review_cards(conn)
        if refreshed:
            log.info("review cards: %d got a new sentence", refreshed)
        llm.unload()  # give the memory back right away
        summary = {"produced": produced, "rejected": rejected, "minutes": round((time.monotonic() - t0) / 60, 1),
                   "relations": relations, "enriched_words": enriched_words, "part5": p5_made,
                   "part5_rejected": p5_rejected, "translated": translated, "drafts_published": vetted,
                   "drafts_dropped": dropped, "stopped": stopped, "notes": notes}
        with conn:
            conn.execute("UPDATE batch_runs SET finished_at = ?, produced = ?, rejected = ?, notes = ? WHERE id = ?",
                         (db.now_iso(), produced, rejected, json.dumps(summary, ensure_ascii=False), run_id))
            if finish_jobs or not hit_limit:
                conn.execute("UPDATE job_requests SET status = 'done' WHERE status = 'pending' AND requested_at <= ?",
                             (started,))
    return summary
