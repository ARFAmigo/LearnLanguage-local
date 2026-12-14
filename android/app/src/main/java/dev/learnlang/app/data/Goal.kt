package dev.learnlang.app.data

import java.time.LocalDate
import kotlinx.serialization.Serializable
import kotlin.math.roundToInt

/** A TOEIC L&R score the user typed in: an official result or a full practice test from a book. */
@Serializable
data class ScoreRecord(
    val day: String,
    val total: Int,
    val listening: Int? = null,   // 5–495
    val reading: Int? = null,     // 5–495
    val source: String = "official", // official | book
)

@Serializable
data class PartScore(val part: Int, val correct: Int, val total: Int)

/** One finished in-app mock test. Raw counts only: the app does not convert them to a TOEIC score. */
@Serializable
data class MockRecord(
    val day: String,
    val kind: String,
    val parts: List<PartScore>,
    val readingSeconds: Int = 0,
    val previouslySeen: Int = 0,  // questions the user had met before (the result is less reliable)
) {
    fun section(listening: Boolean) = parts.filter { (it.part in 2..4) == listening }
        .let { ps -> ps.sumOf { it.correct } to ps.sumOf { it.total } }
}

const val SECTION_MAX = 495

fun validTotal(score: Int) = score in 10..990
fun validSection(score: Int) = score in 5..SECTION_MAX

fun Coach.latestScore(): ScoreRecord? = scores.maxByOrNull { it.day }

/** Past days keep the targets they had, so changing the goal or score never rewrites old 達標 records. */
fun Coach.freezePast(today: LocalDate): Coach {
    val history = plan(today).filter { it.date < today && it.date.toString() !in pastTargets }
        .associate { it.date.toString() to listOf(it.listen, it.read) }
    return copy(pastTargets = pastTargets + history)
}

fun Coach.withTarget(score: Int, today: LocalDate) = freezePast(today).copy(target = score)

fun Coach.withScore(record: ScoreRecord, today: LocalDate) =
    freezePast(today).copy(scores = scores.filterNot { it.day == record.day } + record)

fun Coach.withMock(record: MockRecord, today: LocalDate) = freezePast(today).copy(mocks = mocks + record)

/**
 * How many daily items move from reading to listening (negative: the other way), from -2 to +2.
 * An entered score decides it (each section's gap to half the target); without one, a recent in-app mock
 * may move one item. Product rule, not a prediction.
 */
fun Coach.listeningShift(today: LocalDate = LocalDate.now()): Int {
    val s = latestScore()
    if (s?.listening != null && s.reading != null) {
        val half = target / 2.0
        val diff = (half - s.listening) - (half - s.reading)   // > 0: listening is further from the goal
        return (diff / 50.0).roundToInt().coerceIn(-2, 2)
    }
    val mock = mocks.lastOrNull { it.day >= today.minusDays(30).toString() } ?: return 0
    val (lc, lt) = mock.section(true)
    val (rc, rt) = mock.section(false)
    if (lt < 5 || rt < 5) return 0
    val diff = rc * 100.0 / rt - lc * 100.0 / lt                 // > 0: listening is weaker
    return when { diff >= 15 -> 1; diff <= -15 -> -1; else -> 0 }
}

fun Coach.shiftReason(today: LocalDate = LocalDate.now()): String? {
    val shift = listeningShift(today)
    if (shift == 0) return null
    val s = latestScore()
    val basis = if (s?.listening != null && s.reading != null) "依你輸入的成績（聽力 ${s.listening}、閱讀 ${s.reading}）"
                else "依最近一次模考的答對率"
    return if (shift > 0) "$basis，聽力離目標比較遠，所以每天多排 $shift 題聽力、少排 $shift 題閱讀。"
           else "$basis，閱讀離目標比較遠，所以每天多排 ${-shift} 題閱讀、少排 ${-shift} 題聽力。"
}

data class GoalAdvice(val headline: String, val detail: String, val focus: String)

/** Which parts to stress at a given score. Product judgment from the TOEIC format, not research. */
fun focusFor(score: Int): String = when {
    score < 500 -> "先打基礎：單字複習、Part 5 詞性與時態、Part 2 短問答。"
    score < 700 -> "加強 Part 3／4 抓對話重點，以及 Part 5／6 的文法和詞彙。"
    score < 850 -> "多練 Part 7 閱讀速度和多篇文章，Part 3／4 注意說話者的意圖。"
    else -> "進階字彙、Part 7 雙篇與三篇文章的速度，減少粗心錯誤。"
}

/** An honest check of the goal against the remaining time. Never claims a predicted score. */
fun Coach.goalAdvice(today: LocalDate): GoalAdvice {
    val s = latestScore()
    val left = plan(today).count { it.date >= today }
    val hours = left * minutes / 60.0
    val hoursText = if (hours < 1) "不到 1 小時" else "約 ${hours.roundToInt()} 小時"
    if (s == null) return GoalAdvice(
        "目標 $target 分",
        "還沒有成績。建議先做一次官方試題本的完整模考，或 App 的半套模考，再把結果填進來，計畫會跟著調整。",
        focusFor(target - 100))
    val gap = target - s.total
    val headline = if (gap <= 0) "已達到目標 $target 分" else "目前 ${s.total} 分 → 目標 $target 分，還差 $gap 分"
    val detail = when {
        gap <= 0 -> "可以把目標往上調，或維持目前的練習量保持手感。"
        gap <= 100 -> "計畫剩下 $left 天、$hoursText。照計畫每天練，每月做一次模考確認進度。"
        gap <= 200 -> "計畫剩下 $left 天、$hoursText，差距不小。建議週末加做一次半套模考，或把每天時間拉長。"
        else -> "計畫剩下 $left 天、$hoursText，差距很大，只靠每天 $minutes 分鐘很難在期限內達到。" +
            "建議拉長天數、增加時間，或先設一個中間目標（例如 ${((s.total + 150) / 5) * 5} 分）。"
    }
    return GoalAdvice(headline, detail + "（這是經驗判斷，不是分數預測。）", focusFor(s.total))
}
