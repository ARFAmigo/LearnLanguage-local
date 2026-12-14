package dev.learnlang.app.data

/** Rate is descriptive. Selection uses a smoothed miss rate so a single miss doesn't dominate. */
data class SkillRate(val name: String, val hits: Int, val n: Int, val repeated: Boolean = false) {
    val percent get() = if (n == 0) 0 else hits * 100 / n
    val label get() = when {
        n < MIN_EVIDENCE -> "累積中"
        percent < 60 -> "加強"
        repeated && percent >= 80 -> "已熟練本課題目"  // same few questions again: memory, not transfer
        percent >= 80 -> "擅長"
        else -> "熟悉中"
    }
    val summary get() = if (n == 0) "未練習" else "$hits/$n · $percent% · $label"
    /** Smoothed miss rate. The strong prior (+6) keeps one early miss from outranking a long weak record:
     *  0/1 → 0.29, 3/6 → 0.33. Unpractised = 1/6. */
    val priority get() = (n - hits + 1.0) / (n + 6.0)
}

const val MIN_EVIDENCE = 3          // distinct questions before a skill can be called weak or recommended
const val UNKNOWN_PRIORITY = 1.0 / 6

/** A short lesson has only a few questions that repeat in rounds: keep one result per question (the latest). */
const val LESSON_QUESTIONS = 4

fun List<Boolean>.rate(name: String): SkillRate {
    val rows = takeLast(12)
    return SkillRate(name, rows.count { it }, rows.size)
}

fun Coach.grammarRate(name: String): SkillRate {
    val all = lessonResults[name].orEmpty()
    return all.takeLast(LESSON_QUESTIONS).rate(name).copy(repeated = all.size > LESSON_QUESTIONS)
}

fun Coach.answerLesson(name: String, index: Int, correct: Boolean): Coach {
    val previous = lessonResults[name].orEmpty()
    if (previous.size != index) return this
    return copy(lessonResults = lessonResults + (name to previous + correct))
}

fun Coach.writingRates(): List<SkillRate> {
    val topics = writingBank.associate { it.id to it.topic }
    return writing.filter { it.lang == "en" && it.result != "check" && it.first != "check" && it.task in topics }
        .groupBy { topics.getValue(it.task) }.map { (name, logs) -> logs.map { it.result == "solo" }.rate(name) }
}

/** First attempt per question: redoing a missed question after reading its explanation shows memory, so it
 *  must not erase the miss. Only new questions move the rate. */
fun Coach.testRates(): List<SkillRate> = activeLog().distinctBy { it.id }
    .groupBy { it.skill }.map { (skill,rows) -> rows.map { it.correct }.rate(skill) }

fun Coach.suggestLesson(names: List<String>, attempted: List<String>): String {
    val past = testRates().associateBy { it.name }
    val available = names.filterNot { it in attempted }.ifEmpty { names }
    // Reserve the third slot for breadth. Break early ties by sampling less familiar topics.
    if (attempted.size == 2) return available.minBy { lessonResults[it].orEmpty().size }
    return available.maxBy { name ->
        val rate = grammarRate(name)
        val related = past[name]?.priority ?: UNKNOWN_PRIORITY
        rate.priority + 0.35 * related
    }
}

data class Part5Focus(val rate: SkillRate, val misses: Int, val unsure: Int, val latest: ResultLog?,
                      val questions: List<Int>)

/** Newest 12 distinct Part 5 questions per skill, each with its FIRST result. */
fun Coach.part5Evidence() = activeLog().filter { it.id > 0 }.distinctBy { it.id }.asReversed()
    .groupBy { it.skill }.mapValues { it.value.take(12) }

fun AppState.topicIds(topic: String, count: Int = 3): List<Int> {
    val pool = available5().filter { (it.title ?: "綜合") == topic }.flatMap { it.questions }.map { it.id }
    val history = coach.activeLog().withIndex().associateBy { it.value.id }
    return pool.sortedWith(compareBy<Int> { id ->
        val last = history[id]?.value
        when {
            last == null && id !in answers -> 0
            last?.correct == false -> 1
            last?.unsure == true -> 2
            else -> 3
        }
    }.thenBy { history[it]?.index ?: -1 }).take(count)
}

fun AppState.part5Focus(): Part5Focus? {
    val pool = available5().flatMap { it.questions }.map { it.id }.toSet()
    return coach.part5Evidence().mapNotNull { (title, rows) ->
        val trouble = rows.filter { !it.correct || it.unsure }
        if (trouble.isEmpty() || rows.size < MIN_EVIDENCE) return@mapNotNull null  // same rule as "累積中"
        val picks = topicIds(title)
        if (picks.isEmpty()) return@mapNotNull null
        val rate = rows.map { it.correct }.rate(title)
        val latest = trouble.firstOrNull { !it.correct && it.id in pool } ?: trouble.firstOrNull { it.id in pool }
        Part5Focus(rate, rows.count { !it.correct }, rows.count { it.correct && it.unsure }, latest, picks)
    }.maxByOrNull { (it.misses + 0.5 * it.unsure + 1.0) / (it.rate.n + 6.0) }
}
