package dev.learnlang.app.data

import kotlin.random.Random

/**
 * In-app TOEIC-style mock test (no Part 1). Follows the real format and rules: listening audio runs without
 * pausing, reading has one countdown (45 s per question, as 100 questions in 75 minutes). Raw counts only.
 *
 * counts: questions for Part 2 / 5, sets for Part 3 / 4 / 6 / 7 (a full test is 25, 13, 10, 30, 4 and ~18).
 */
enum class MockKind(val label: String, val note: String, val counts: Map<Int, Int>) {
    MINI("迷你模考", "每個 Part 抽幾題，約 20–25 分鐘", mapOf(2 to 5, 3 to 1, 4 to 1, 5 to 10, 6 to 1, 7 to 1)),
    LISTENING("聽力半套", "Part 2–4，音檔一路播完，不能暫停", mapOf(2 to 25, 3 to 13, 4 to 10)),
    READING("閱讀半套", "Part 5–7，每題 45 秒合併計時", mapOf(5 to 30, 6 to 4, 7 to 18)),
    FULL("完整模考", "Part 2–7，題目夠的時候約 2 小時", mapOf(2 to 25, 3 to 13, 4 to 10, 5 to 30, 6 to 4, 7 to 18)),
}

const val READING_SECONDS_PER_QUESTION = 45
const val PART2_GAP_SECONDS = 5          // answer time after each Part 2 item
const val SET_GAP_SECONDS_PER_QUESTION = 8 // after a Part 3 / 4 recording, per question

/** A Part 2 item: the question and responses are only heard, never printed (as in the real test). */
data class Part2Source(val id: Int, val text: String, val choices: List<String>, val key: Char, val note: String,
                       val audio: String)

data class Part5Source(val question: Question, val skill: String)

data class MockQuestion(
    val no: Int, val part: Int, val text: String, val choices: List<String>, val key: Char, val note: String,
    val logId: Int, val skill: String, val part5Id: Int? = null,
)

/** One screen of the test: a Part 2 item, a Part 3 / 4 recording with its questions, a Part 5 sentence,
 *  or a Part 6 / 7 passage with its questions. */
data class MockGroup(val part: Int, val title: String, val passage: String, val audio: String?, val gapSeconds: Int,
                     val questions: List<MockQuestion>)

data class MockExam(val kind: MockKind, val listening: List<MockGroup>, val reading: List<MockGroup>,
                    val previouslySeen: Int) {
    val questions get() = (listening + reading).flatMap { it.questions }
    val readingSeconds get() = reading.sumOf { it.questions.size } * READING_SECONDS_PER_QUESTION
    val listeningCount get() = listening.sumOf { it.questions.size }
    val readingCount get() = reading.sumOf { it.questions.size }

    fun partScores(picks: Map<Int, Char>): List<PartScore> = questions.groupBy { it.part }.toSortedMap()
        .map { (part, qs) -> PartScore(part, qs.count { picks[it.no] == it.key }, qs.size) }

    /** Results for the learning log: only answered questions (a skipped one says nothing about the skill). */
    fun logs(picks: Map<Int, Char>, day: String): List<ResultLog> = questions.mapNotNull { q ->
        picks[q.no]?.let { ResultLog(day, q.logId, q.skill, it == q.key) }
    }

    fun part5Answers(picks: Map<Int, Char>): Map<Int, String> = questions.mapNotNull { q ->
        val id = q.part5Id ?: return@mapNotNull null
        picks[q.no]?.let { id to it.toString() }
    }.toMap()

    fun record(picks: Map<Int, Char>, day: String, readingUsed: Int) =
        MockRecord(day, kind.name, partScores(picks), readingUsed, previouslySeen)
}

/**
 * Builds a paper from what the phone has. Questions the user has never met come first, so a mock measures
 * more than memory; the result says how many had been seen before.
 */
fun buildMock(kind: MockKind, part2: List<Part2Source>, sets: List<PracticeSet>, part5: List<Part5Source>,
              coach: Coach, answered: Set<Int>, random: Random = Random.Default): MockExam {
    val logged = coach.log.map { it.id }.toSet()
    fun setSeen(s: PracticeSet) = s.questions.indices.any { (-1000 - s.id * 10 - it) in logged } || s.id in coach.drafts
    fun <T> choose(items: List<T>, n: Int, seen: (T) -> Boolean) = items.shuffled(random).sortedBy(seen).take(n)

    var no = 0
    var seenCount = 0
    fun count(n: Int) = kind.counts[n] ?: 0

    val p2 = choose(part2, count(2)) { audioLogId(it.id) in logged }.map { s ->
        if (audioLogId(s.id) in logged) seenCount++
        MockGroup(2, "Part 2", "", s.audio, PART2_GAP_SECONDS,
            listOf(MockQuestion(++no, 2, s.text, s.choices, s.key, s.note, audioLogId(s.id), "聽力應答")))
    }
    fun setGroups(part: Int): List<MockGroup> =
        choose(sets.filter { it.part == part }, count(part), ::setSeen).map { s ->
            if (setSeen(s)) seenCount += s.questions.size
            val audio = if (s.audio) (if (s.id < EMBEDDED_RECORDINGS) "set:${s.id}" else "file:exercise-${s.id}.wav") else null
            MockGroup(part, s.title, s.passage, audio, SET_GAP_SECONDS_PER_QUESTION * s.questions.size,
                s.questions.mapIndexed { i, q ->
                    MockQuestion(++no, part, q.text, q.choices, q.key, q.note, -1000 - s.id * 10 - i, s.skill)
                })
        }
    val listening = p2 + setGroups(3) + setGroups(4)
    val p5 = choose(part5, count(5)) { it.question.id in answered || it.question.id in logged }.map { s ->
        val q = s.question
        if (q.id in answered || q.id in logged) seenCount++
        MockGroup(5, "Part 5", "", null, 0, listOf(MockQuestion(++no, 5, q.stem, q.options.map { it.text },
            q.answer.first(), q.explanationZh, q.id, s.skill, part5Id = q.id)))
    }
    val reading = p5 + setGroups(6) + setGroups(7)
    return MockExam(kind, listening, reading, seenCount)
}

/** Built-in Part 3 / 4 recordings bundled with the app (sets 0–5); downloaded sets carry their own file. */
const val EMBEDDED_RECORDINGS = 6
