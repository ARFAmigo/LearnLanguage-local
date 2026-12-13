package dev.learnlang.app.data

import java.time.LocalDate

data class PlanDay(
    val date: LocalDate, val index: Int, val phase: Int, val listen: Int, val read: Int,
    val rows: List<ResultLog>, val reason: String, val sentences: Int = 0
) {
    val heard = rows.count { it.listening }
    val written = rows.size - heard + sentences
    val credited = minOf(heard, listen) + minOf(written, read)
    val total = listen + read
    val met = credited == total
}

fun Coach.plan(today: LocalDate): List<PlanDay> {
    // While paused show the dates that would apply if resumed today.
    val dates = resume(today).calendar()
    val byDay = activeLog().groupBy { it.day }
    val sentences = creditedSentences()
    val shift = shiftReason(today)
    return dates.mapIndexed { i, date ->
        val key = date.toString()
        val small = key in light
        val frozen = pastTargets[key]
        val (a,b) = if (frozen != null) frozen[0] to frozen[1] else targets(i, small)
        val phase = i * 6 / days
        val base = when {
            small -> "這天選了 3 分鐘模式。聽一句、讀兩題，忙的時候也能保持手感。"
            frozen != null -> "這是當時的練習份量。調整每天的時間後，過去的達標紀錄仍按原目標計算。"
            minutes == 20 -> "20 分鐘安排 5 題聽力、10 題閱讀，留時間重聽與看詳解。可拆成兩次做。"
            boost(i) -> (if (phase == 3) "這一階段以情境聽力為主。" else "每個計畫週的第 2、5 天加強聽力。") +
                "把一題閱讀換成聽力，總量不增加，練習在聲音結束前抓住重點。"
            minutes == 10 -> "約 10 分鐘分兩小組。3 題聽力剛好能練一段對話，5 題閱讀可做一組短填空。閱讀多兩題，方便反覆對照句子與解析。"
            else -> "先用短問答練聽懂關鍵字，再做閱讀，留時間辨認句型和看解析。每週穿插聽力加強日，避免每天只練同一種題型。"
        }
        val reason = if (small || frozen != null) base else listOfNotNull(base, shift).joinToString(" ")
        PlanDay(date, i, phase, a, b, byDay[key].orEmpty(), reason, sentences[key] ?: 0)
    }
}

/** Sentences that count toward the day's reading target: looking at the answer only ("review") does not,
 *  and rewriting the same sentence on the same day counts once. */
fun Coach.creditedSentences(): Map<String, Int> =
    writing.filter { it.lang == "en" && it.result != "review" }.distinctBy { it.day to it.task }
        .groupingBy { it.day }.eachCount()
