"""CEFR levels.

Word levels are *estimated* from ECDICT data (exam tags, COCA frequency rank, Oxford 3000 flag), because the
official Oxford/Cambridge CEFR word lists are copyrighted. Good enough to pick words of a suitable difficulty;
replace `estimate_level` if a license-safe CEFR list becomes available.
"""

from __future__ import annotations

LEVELS = ("A1", "A2", "B1", "B2", "C1", "C2")
TESTED_LEVELS = ("A1", "A2", "B1", "B2", "C1")  # the placement test covers these
DEFAULT_LEVEL = "B1"

DESCRIPTIONS = {
    "A1": "入門：認得最基本的單字和簡單句子",
    "A2": "基礎：看得懂簡短的日常訊息",
    "B1": "中級：看得懂一般工作郵件和通知（TOEIC 約 550 分以上）",
    "B2": "中高級：能讀較長的商業文章（TOEIC 約 785 分以上）",
    "C1": "高級：幾乎所有商業文件都沒問題（TOEIC 約 945 分以上）",
    "C2": "精通：接近母語人士",
}


def estimate_level(tags: str | None, frq: int | None, oxford: bool, collins: int | None) -> str | None:
    t = set((tags or "").split())
    rank = frq if frq and frq > 0 else 10**9
    school = bool(t & {"zk", "gk"})
    if "zk" in t and oxford and rank <= 1000:
        return "A1"
    if "zk" in t and rank <= 3000:
        return "A2"
    if (school or "cet4" in t) and rank <= 6000 or (oxford and rank <= 5000):
        return "B1"
    if (school or t & {"cet4", "cet6", "ky"}) and rank <= 12000 or (collins or 0) >= 3:
        return "B2"
    if t & {"toefl", "ielts", "gre", "cet6"} or rank <= 20000:
        return "C1"
    return None  # rare words: not used for placement or core words


def level_index(level: str) -> int:
    return LEVELS.index(level)


def shift(level: str, delta: int) -> str:
    return LEVELS[max(0, min(len(LEVELS) - 1, level_index(level) + delta))]
