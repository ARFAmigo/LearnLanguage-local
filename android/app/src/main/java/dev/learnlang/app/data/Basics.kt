package dev.learnlang.app.data

import java.time.LocalDate
import kotlinx.serialization.Serializable

/**
 * 「打基礎」(#23): one usage a day, practised in three steps — recall words, listen and shadow one model
 * sentence, then write another sentence of the same usage. Only authored sentences from [writingBank] are used.
 *
 * Today has one progress: a step already done in either focus stays done, the rest follow the chosen focus.
 */
object StudyFocus {
    const val TOEIC = "toeic"
    const val BASICS = "basics"
}

/** One basics step on one day, for the one-week trial record. step: 2 = listen and shadow, 3 = writing opened. */
@Serializable
data class BasicsLog(
    val day: String,
    val step: Int,
    val task: String = "",
    val seconds: Int = 0,
    val skipped: Boolean = false,
    val lang: String = "en",
    val mode: String = StudyFocus.BASICS,
)

/** The order usages come in: simplest first. */
val BASICS_TOPICS = listOf("habit", "past", "negative", "future", "plan", "request", "must", "reason")

private fun topicName(type: String) = writingBank.first { it.id.startsWith("$type-") }.topic

/** Today's usage: the next one after the days already practised, so no usage is skipped. Stable within a day. */
fun Coach.basicsTopic(today: LocalDate): String {
    val before = basics.filter { it.lang == "en" && it.day < today.toString() }.map { it.day }.toSet().size
    return BASICS_TOPICS[before % BASICS_TOPICS.size]
}

fun Coach.basicsTopicName(today: LocalDate) = topicName(basicsTopic(today))

/** The model sentence for step 2 and the sentence to write in step 3: two different sentences of today's usage. */
fun Coach.basicsTasks(today: LocalDate): Pair<WritingTask, WritingTask> {
    val type = basicsTopic(today)
    val tasks = writingBank.filter { it.id.substringBefore('-') == type }.sortedBy { it.id }
    val date = today.toString()
    val history = writing.filter { it.lang == "en" }
    // Today's choices are kept once made, so reopening the app gives the same sentences.
    val listened = basics.firstOrNull { it.day == date && it.step == 2 && it.task.isNotEmpty() }?.task
    val written = history.firstOrNull { it.day == date && it.task.substringBefore('-') == type }?.task
    val heard = basics.filter { it.step == 2 && it.day < date }.map { it.task }.toSet()
    val wrote = history.filter { it.day < date }.map { it.task }.toSet()
    val rotate = today.toEpochDay().toInt().mod(tasks.size)
    val ordered = tasks.drop(rotate) + tasks.take(rotate)
    val write = tasks.find { it.id == written } ?: ordered.firstOrNull { it.id !in wrote && it.id != listened }
        ?: ordered.first { it.id != listened }
    val listen = tasks.find { it.id == listened } ?: ordered.firstOrNull { it.id != write.id && it.id !in heard }
        ?: ordered.first { it.id != write.id }
    return listen to write
}

/** Basics step 3 counts a sentence of today's usage written today without only looking at the answer. */
private fun Coach.basicsWritten(today: LocalDate): Boolean {
    val type = basicsTopic(today)
    return writing.any { it.lang == "en" && it.day == today.toString() && it.result != "review" &&
        it.task.substringBefore('-') == type }
}

fun Coach.basicsSteps(today: LocalDate, wordsDue: Int, wordsReviewed: Int): List<TodayStep> {
    val date = today.toString()
    val (listen, write) = basicsTasks(today)
    val wordTarget = minOf(WORD_STEP_MAX, wordsDue + wordsReviewed)
    val words = TodayStep(StepKind.Words, "單字回想",
        if (wordTarget == 0) "今天沒有到期的詞卡。今天的用法會用到：" + (listen.tips + write.tips).map { it.lemma }.distinct().joinToString("、")
        else "到期詞卡 $wordTarget 張，先想再翻",
        minOf(wordsReviewed, wordTarget), wordTarget, skipped = wordTarget == 0)
    val shadow = basics.lastOrNull { it.day == date && it.step == 2 }
    val heard = TodayStep(StepKind.Listen, "聽一句、跟讀",
        if (shadow?.skipped == true) "今天跳過" else "先聽再看：${listen.topic}",
        if (shadow != null && !shadow.skipped) 1 else 0, 1, skipped = shadow?.skipped == true)
    val wrote = TodayStep(StepKind.Writing, "換個說法自己寫", "寫一句「${write.topic}」，卡住再開提示",
        if (basicsWritten(today)) 1 else 0, 1)
    return listOf(words, heard, wrote)
}

/**
 * Today's three steps for the chosen focus. A step finished in the other focus stays finished (one progress a
 * day); a step only skipped there does not count, so switching never hides work.
 */
fun Coach.stepsFor(today: LocalDate, wordsDue: Int, wordsReviewed: Int): List<TodayStep> {
    val toeic = todaySteps(today, wordsDue, wordsReviewed)
    val basics = basicsSteps(today, wordsDue, wordsReviewed)
    val (mine, other) = if (studyFocus == StudyFocus.BASICS) basics to toeic else toeic to basics
    return mine.indices.map { i ->
        val done = other[i]
        if (!mine[i].complete && done.complete && !done.skipped) done else mine[i]
    }
}

/** One row of the trial record: how a basics day went. */
data class BasicsDay(
    val day: String,
    val topic: String,
    val seconds: Int,
    val stuck: List<String>,        // steps 2 and 3 not done or skipped (word recall is counted elsewhere)
    val help: String?,              // step 3: 無提示 / 用提示 / 排序 / 看答案 / 待核對, or null when not written
)

private fun helpLabel(log: WritingLog) = when (log.result) {
    "solo" -> "無提示"
    "hint" -> "用提示"
    "sort" -> "排序"
    "review" -> "看答案"
    "check", "alt" -> "待核對"
    "fixed" -> "訂正後對"
    else -> log.result
}

/** The last 7 days that had any basics activity, newest first. */
fun Coach.basicsTrial(today: LocalDate): List<BasicsDay> {
    val from = today.minusDays(6).toString()
    val days = basics.filter { it.lang == "en" && it.day in from..today.toString() }.map { it.day }
    return days.toSet().sortedDescending().map { day ->
        val date = LocalDate.parse(day)
        val type = basicsTopic(date)
        val shadow = basics.lastOrNull { it.day == day && it.step == 2 }
        val wrote = writing.filter { it.lang == "en" && it.day == day && it.task.substringBefore('-') == type }
        val stuck = buildList {
            if (shadow == null) add("沒聽") else if (shadow.skipped) add("跳過聽讀")
            if (wrote.none { it.result != "review" }) add(if (wrote.isEmpty()) "沒寫" else "只看答案")
        }
        BasicsDay(day, topicName(type), (shadow?.seconds ?: 0) + wrote.sumOf { it.seconds }, stuck,
                  wrote.firstOrNull()?.let(::helpLabel))
    }
}

/**
 * Honest progress on new sentences: of the basics sentences written for the first time at least two days after
 * that usage was last practised, how many were right the first time without any help.
 */
data class FreshSentences(val tried: Int, val solo: Int)

fun Coach.freshSentences(): FreshSentences {
    val history = writing.filter { it.lang == "en" }
    var tried = 0
    var solo = 0
    history.forEachIndexed { i, log ->
        val type = log.task.substringBefore('-')
        val earlier = history.take(i)
        if (earlier.any { it.task == log.task }) return@forEachIndexed          // not a new sentence
        val last = earlier.lastOrNull { it.task.substringBefore('-') == type } ?: return@forEachIndexed
        if (LocalDate.parse(log.day).toEpochDay() - LocalDate.parse(last.day).toEpochDay() < 2) return@forEachIndexed
        tried++
        if (log.first == "ok" && log.result == "solo") solo++
    }
    return FreshSentences(tried, solo)
}
