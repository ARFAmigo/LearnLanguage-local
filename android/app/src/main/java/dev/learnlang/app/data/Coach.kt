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
    val studyFocus: String = StudyFocus.TOEIC,             // today's focus: 多益 or 打基礎 (#23)
    val basics: List<BasicsLog> = emptyList(),   // 打基礎 step records for the trial week (#23)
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

/** Real Part 5 sentences have about 14-25 words; under 12 is a short drill sentence. */
fun isShortStem(stem: String) = stem.replace("____", " x ").split(" ").count { it.isNotBlank() } < 12

/** The weakest skill may fill at most this many questions of a set (about 40 %): 3→1, 5→2, 10→4. */
fun weakQuota(count: Int) = maxOf(1, count * 2 / 5)

/**
 * One practice set (#10): the weakest skill gets at most [weakQuota] questions, the rest go round-robin over the
 * other skills, and the weak ones are spread through the set instead of coming one after another. Only when the
 * other skills run out does the weak skill fill the set. [ids] keeps its order within each skill.
 */
fun mixBySkill(ids: List<Int>, skillOf: (Int) -> String?, priority: (String?) -> Double, count: Int): List<Int> {
    if (ids.isEmpty() || count <= 0) return emptyList()
    val bySkill = ids.distinct().groupBy(skillOf)
    val skills = bySkill.keys.sortedByDescending(priority)   // stable: equal priorities keep their first appearance
    val weak = bySkill.getValue(skills.first()).take(weakQuota(count)).toMutableList()
    val queues = skills.drop(1).map { bySkill.getValue(it).toMutableList() }
    val others = mutableListOf<Int>()
    while (others.size < count - weak.size && queues.any { it.isNotEmpty() }) {
        for (q in queues) if (q.isNotEmpty() && others.size < count - weak.size) others += q.removeAt(0)
    }
    weak += bySkill.getValue(skills.first()).drop(weak.size).take(count - weak.size - others.size)
    // spread: the gaps between weak questions are filled first, then the two ends
    val gaps = List(weak.size + 1) { mutableListOf<Int>() }
    val order = (1 until weak.size) + listOf(0, weak.size)
    others.forEachIndexed { i, id -> gaps[order[i % order.size]] += id }
    return buildList { weak.forEachIndexed { i, id -> addAll(gaps[i]); add(id) }; addAll(gaps[weak.size]) }
}

fun AppState.practiceIds(review: Boolean, count: Int): List<Int> {
    val all = available5().flatMap { p -> p.questions.map { it.id to p.title } }.toMap()
    // early hand-written questions are much shorter than real Part 5 sentences: they come last (#14)
    val short = available5().flatMap { it.questions }.filter { isShortStem(it.stem) }.map { it.id }.toSet()
    val fresh = all.keys.filterNot { it in answers }.sortedBy { it in short }
    if (!review) {
        val weights = coach.testRates().associate { it.name to it.priority }
        val priority = { skill: String? -> weights[skill] ?: UNKNOWN_PRIORITY }
        if (fresh.isNotEmpty()) return mixBySkill(fresh, { all[it] }, priority, count)
        val last = coach.activeLog().mapIndexed { i, r -> r.id to i }.toMap()
        return mixBySkill(all.keys.sortedBy { last[it] ?: -1 }, { all[it] }, priority, count)
    }
    val preferred = part5Focus()?.rate?.name
    val weak = coach.weak().sortedByDescending { it.skill == preferred }
    val variants = weak.mapNotNull { r -> fresh.firstOrNull { all[it] == r.skill } }
    val originals = weak.map { it.id }.filter { it in all }
    val related = fresh.filter { id -> weak.any { it.skill == all[id] } }
    return (variants + originals + related).distinct().take(count).ifEmpty { practiceIds(false, count) }
}
