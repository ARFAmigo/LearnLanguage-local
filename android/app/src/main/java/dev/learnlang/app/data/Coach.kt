package dev.learnlang.app.data

import java.time.LocalDate
import kotlinx.serialization.Serializable

@Serializable
data class ResultLog(val day: String, val id: Int, val skill: String, val correct: Boolean,
                     val unsure: Boolean = false, val seconds: Int = 0) {
    val listening get() = id < 0 && skill != "段落填空" && skill != "閱讀理解"
}

@Serializable
data class Coach(
    val lessonResults: Map<String,List<Boolean>> = emptyMap(),
    val writing: List<WritingLog> = emptyList(),
    // Local-only text for optional comparison. Never included in SyncRequest.
    val writingChecks: Map<String,String> = emptyMap(),
    val listenLater: Set<String> = emptySet(),
    val exercises: List<PracticeSet> = emptyList(),
    val quality: Map<String, Int> = emptyMap(),
    val start: String = LocalDate.now().toString(),
    val days: Int = 90,
    val minutes: Int = 10,
    val paused: String? = null,
    val breaks: List<String> = emptyList(),
    val light: Set<String> = emptySet(),
    val log: List<ResultLog> = emptyList(),
    val pastTargets: Map<String, List<Int>> = emptyMap(),
    val drafts: Map<Int, String> = emptyMap(),
    val reports: Map<Int, String> = emptyMap(),
    val blocked: Set<Int> = emptySet(),
    val target: Int = 650,                       // TOEIC goal, set by the user (10–990)
    val scores: List<ScoreRecord> = emptyList(), // official or practice-book results typed in
    val mocks: List<MockRecord> = emptyList(),   // in-app mock tests (raw counts)
    val reviewedDays: Set<String> = emptySet(),  // days the 回顧 step of today's tasks was done (#4)
) {
    fun activeLog() = log.filter { it.id !in blocked && it.id !in reports }
    fun calendar(): List<LocalDate> = generateSequence(LocalDate.parse(start)) { it.plusDays(1) }
        .filterNot { it.toString() in breaks }.take(days).toList()

    fun resume(today: LocalDate): Coach {
        val from = paused ?: return this
        val skipped = generateSequence(LocalDate.parse(from)) { it.plusDays(1) }.takeWhile { it < today }
        return copy(paused = null, breaks = breaks + skipped.map { it.toString() }.toList())
    }

    fun adjust(length: Int, time: Int, today: LocalDate): Coach {
        val history = plan(today).filter { it.date < today }.associate {
            it.date.toString() to listOf(it.listen, it.read)
        }
        return copy(days = length, minutes = time, pastTargets = pastTargets + history)
    }

    fun boost(day: Int) = day in 0 until days && (day * 6 / days == 3 || day % 7 in listOf(1,4))

    fun targets(day: Int, lightDay: Boolean): Pair<Int, Int> {
        if (lightDay) return 1 to 2
        val listeningDay = boost(day)
        val extra = if (listeningDay) 1 else 0
        val (listen, read) = when (minutes) {
            5 -> (1+extra) to (3-extra)
            15 -> (4+extra) to (8-extra)
            20 -> 5 to 10
            else -> (3+extra) to (5-extra)
        }
        // the weaker section (from the entered score or a recent mock) gets more of the same total
        val total = listen + read
        val shifted = (listen + listeningShift()).coerceIn(1, total - 1)
        return shifted to total - shifted
    }

    fun weak(): List<ResultLog> = activeLog().filter { it.id > 0 }.associateBy { it.id }.values
        .filter { !it.correct || it.unsure }.sortedBy { it.day }
}

fun AppState.available5() = part5Items.filter { p ->
    p.questions.none { it.id in coach.reports || it.id in coach.blocked }
}

fun AppState.practiceIds(review: Boolean, count: Int): List<Int> {
    val all = available5().flatMap { p -> p.questions.map { it.id to p.title } }.toMap()
    val fresh = all.keys.filterNot { it in answers }
    if (!review) {
        if (fresh.isNotEmpty()) {
            val weights = coach.testRates().associate { it.name to it.priority }
            val priority = fresh.sortedByDescending { weights[all[it]] ?: UNKNOWN_PRIORITY }
            // Prefer weaker skills but retain at least one other topic when available.
            val main = all[priority.first()]
            val mix = priority.firstOrNull { all[it] != main }
            return (priority.take(2) + listOfNotNull(mix) + priority).distinct().take(count)
        }
        val last = coach.activeLog().mapIndexed { i, r -> r.id to i }.toMap()
        return all.keys.sortedBy { last[it] ?: -1 }.take(count)
    }
    val preferred = part5Focus()?.rate?.name
    val weak = coach.weak().sortedByDescending { it.skill == preferred }
    val variants = weak.mapNotNull { r -> fresh.firstOrNull { all[it] == r.skill } }
    val originals = weak.map { it.id }.filter { it in all }
    val related = fresh.filter { id -> weak.any { it.skill == all[id] } }
    return (variants + originals + related).distinct().take(count).ifEmpty { practiceIds(false, count) }
}
