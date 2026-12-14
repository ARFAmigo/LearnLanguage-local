package dev.learnlang.app.data

import java.time.LocalDate

/**
 * Today's three steps (#4): word recall, main practice, then a rotating last step. Done when every step is
 * done or skipped; nothing more is added after that ("自由練習" is optional).
 *
 * Counting rules follow the existing statistics: looking at an answer is not practice, a question counts
 * once per day, and the first answer of a question is what "first try" means.
 */
enum class StepKind { Words, Main, Writing, Review, Listen }

data class TodayStep(
    val kind: StepKind,
    val title: String,
    val detail: String,
    val done: Int,
    val target: Int,
    val skipped: Boolean = false,
) {
    val complete get() = skipped || done >= target
}

data class TodaySummary(val answered: Int, val firstTry: Int, val firstTotal: Int, val fixed: Int, val sentences: Int)

const val WORD_STEP_MAX = 5

/** Wrong or unsure Part 5 questions answered today, most recent first: the review step picks the first. */
fun Coach.reviewCandidates(today: LocalDate): List<ResultLog> =
    activeLog().filter { it.day == today.toString() && it.id > 0 && (!it.correct || it.unsure) }
        .reversed().distinctBy { it.id }

fun Coach.todaySteps(today: LocalDate, wordsDue: Int, wordsReviewed: Int): List<TodayStep> {
    val date = today.toString()
    val day = calendar().indexOf(today)
    val light = date in light
    val (listen, read) = targets(day.coerceAtLeast(0), light)
    val logs = activeLog().filter { it.day == date }.distinctBy { it.id }
    val sentences = creditedSentences()[date] ?: 0
    val writingDay = day % 2 == 0 && !light

    // 1. word recall: up to 5 due cards; skipped (not padded) when nothing is due
    val wordTarget = minOf(WORD_STEP_MAX, wordsDue + wordsReviewed)
    val words = TodayStep(StepKind.Words, "單字回想",
        if (wordTarget == 0) "今天沒有到期的詞卡" else "到期詞卡 $wordTarget 張，先想再翻",
        minOf(wordsReviewed, wordTarget), wordTarget, skipped = wordTarget == 0)

    // 2. main practice: the plan's listening and reading counts. On a writing day the first sentence belongs to
    // step 3; further sentences still stand in for reading questions, as in the plan.
    val heard = logs.count { it.listening }
    val readDone = logs.count { !it.listening } + (if (writingDay) (sentences - 1).coerceAtLeast(0) else sentences)
    val main = TodayStep(StepKind.Main, "主練習",
        "聽力 $listen 題、閱讀 $read 題" + if (light) "（3 分鐘版）" else "",
        minOf(heard, listen) + minOf(readDone, read), listen + read)

    // 3. rotation: one Chinese-to-English sentence, or a second look at today's least sure question
    val last = when {
        light -> TodayStep(StepKind.Review, "回顧", "3 分鐘版今天略過", 0, 1, skipped = true)
        writingDay -> TodayStep(StepKind.Writing, "中翻英", "自己寫 1 句，卡住可用提示", minOf(sentences, 1), 1)
        else -> {
            val reviewed = date in reviewedDays
            val pending = reviewCandidates(today).isNotEmpty()
            TodayStep(StepKind.Review, "回顧沒把握的題目",
                when { reviewed -> "已回顧"; pending -> "先說出理由，再看解析"
                       main.complete -> "今天沒有答錯或沒把握的題目"; else -> "主練習做完後，回顧最沒把握的一題" },
                if (reviewed) 1 else 0, 1, skipped = !reviewed && !pending && main.complete)
        }
    }
    return listOf(words, main, last)
}

fun List<TodayStep>.allDone() = all { it.complete }

fun List<TodayStep>.next() = firstOrNull { !it.complete }

/** What today looked like: questions answered, how many were right on the first try, how many were fixed. */
fun Coach.todaySummary(today: LocalDate): TodaySummary {
    val date = today.toString()
    val all = activeLog()
    val todays = all.filter { it.day == date }
    val firstEver = all.groupBy { it.id }.mapValues { it.value.first() }
    val firsts = firstEver.values.filter { it.day == date }
    val fixed = todays.groupBy { it.id }.count { (id, rows) ->
        val first = firstEver.getValue(id)
        !first.correct && first.day <= date && rows.any { it !== first && it.correct }
    }
    return TodaySummary(todays.distinctBy { it.id }.size, firsts.count { it.correct && !it.unsure }, firsts.size,
                        fixed, creditedSentences()[date] ?: 0)
}

/** "近 7 天練了 N 天": any answered question, credited sentence, reviewed word card or basics step. Never resets to zero. */
fun Coach.activeDays(today: LocalDate, wordDays: Collection<String> = emptyList()): Int {
    val from = today.minusDays(6).toString()
    val to = today.toString()
    val days = activeLog().map { it.day } + creditedSentences().keys + wordDays +
        basics.filter { !it.skipped }.map { it.day }
    return days.filter { it in from..to }.toSet().size
}
