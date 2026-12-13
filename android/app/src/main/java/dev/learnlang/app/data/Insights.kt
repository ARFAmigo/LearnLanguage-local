package dev.learnlang.app.data

import java.time.LocalDate

fun audioLogId(track: Int) = if (track < 100) -1-track else -1000-track*10

fun Coach.audioOrder(pool: List<Int>, today: LocalDate = LocalDate.now()): List<Int> {
    val history = activeLog().filter { it.skill == "聽力應答" }
    val last = history.withIndex().associateBy { it.value.id }
    val missed = pool.filter {
        last[audioLogId(it)]?.value?.let { row -> !row.correct && row.day < today.toString() } == true
    }
        .minByOrNull { last.getValue(audioLogId(it)).index }
    val order = pool.sortedBy { last[audioLogId(it)]?.index ?: -1 }
    return (listOfNotNull(missed) + order).distinct()
}

const val WEEKLY_RATE_MIN = 20

data class Weekly(val fresh: List<ResultLog>, val repeats: List<ResultLog>) {
    fun score(list: List<ResultLog>): String = if (list.isEmpty()) "尚無資料"
        else "${list.count { it.correct }}/${list.size} 題答對（${list.count { it.correct } * 100 / list.size}%）"

    fun change(previous: Weekly): String {
        if (fresh.isEmpty() || previous.fresh.isEmpty()) return "兩週都有新題後顯示比較。"
        // with few questions one answer moves the rate by 5-20 points: show counts, not percentage points
        if (fresh.size < WEEKLY_RATE_MIN || previous.fresh.size < WEEKLY_RATE_MIN) {
            val now = fresh.count { it.correct }
            val before = previous.fresh.count { it.correct }
            val diff = now - before
            return "上週 $before/${previous.fresh.size}、本週 $now/${fresh.size}" + when {
                diff > 0 -> "，多答對 $diff 題。"; diff < 0 -> "，少答對 ${-diff} 題。"; else -> "，答對題數一樣。"
            } + "題數少，先看題數就好。"
        }
        val delta = (fresh.count { it.correct } * 100.0 / fresh.size -
            previous.fresh.count { it.correct } * 100.0 / previous.fresh.size).toInt()
        return when {
            delta > 0 -> "新題正確率提高 $delta 個百分點。"
            delta < 0 -> "新題正確率降低 ${-delta} 個百分點。"
            else -> "新題正確率變化不到 1 個百分點。"
        }
    }
}

fun Coach.week(end: LocalDate): Weekly {
    val first = end.minusDays(6).toString()
    val seen = mutableSetOf<Int>()
    val fresh = mutableListOf<ResultLog>()
    val repeats = mutableListOf<ResultLog>()
    for (entry in activeLog()) {
        if (entry.day > end.toString()) continue
        val unseen = seen.add(entry.id)
        if (entry.day < first) continue
        if (unseen) fresh.add(entry) else repeats.add(entry)
    }
    return Weekly(fresh, repeats)
}

data class Focus(val skill: String, val count: Int, val trouble: Int) {
    val setBased get() = skill in listOf("簡短對話","簡短獨白","段落填空","閱讀理解")
    val explanation get() = "近 7 天「$skill」共 $count 題，其中 $trouble 題答錯或沒把握。"
}

fun Coach.focus(today: LocalDate, listening: Boolean): Focus? {
    val since = today.minusDays(6).toString()
    return activeLog().filter { it.listening == listening && it.day in since..today.toString() }
        .associateBy { it.id }.values.groupBy { it.skill }.map { (name, rows) ->
            Focus(name, rows.size, rows.count { !it.correct || it.unsure })
        }.filter { it.trouble > 0 && it.count >= MIN_EVIDENCE }.maxByOrNull { (it.trouble + 1.0) / (it.count + 6) }
}

fun Coach.suggestSet(bank: List<PracticeSet>, skill: String): PracticeSet? {
    val history = activeLog().withIndex().associateBy { it.value.id }
    return bank.filter { it.skill == skill }.minByOrNull { set ->
        if (set.id in drafts) -2 else history[-1000 - set.id*10]?.index ?: -1
    }
}
