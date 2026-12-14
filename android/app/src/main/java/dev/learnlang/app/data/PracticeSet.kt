package dev.learnlang.app.data

import java.time.LocalDate
import kotlinx.serialization.Serializable

@Serializable
data class SetQuestion(val text: String, val choices: List<String>, val key: Char, val note: String)
@Serializable
data class PracticeSet(val id: Int, val part: Int, val title: String, val passage: String,
                       val questions: List<SetQuestion>, val source: String = "embedded") {
    val audio get() = part in 2..4
    val skill get() = when (part) {
        2 -> "聽力應答"
        3 -> "簡短對話"
        4 -> "簡短獨白"
        6 -> "段落填空"
        else -> "閱讀理解"
    }

    fun results(picks: String): List<ResultLog> {
        require(picks.length == questions.size && picks.all { it in 'A'..'D' })
        return questions.mapIndexed { i, q ->
            ResultLog(LocalDate.now().toString(), -1000 - id*10 - i, skill, picks[i] == q.key)
        }
    }
}

fun readSets(lines: List<String>): List<PracticeSet> = buildList {
    val rows = lines.iterator()
    while (rows.hasNext()) {
        val (number, title, passage) = rows.next().split('|')
        val part = number.toInt()
        require(part in listOf(3,4,6,7))
        val questions = List(if (part == 6) 4 else 3) { i ->
            val fields = rows.next().split('|')
            require(fields.size == 7 && fields.none { it.isBlank() })
            require(fields[5].single() in 'A'..'D' && fields.slice(1..4).distinct().size == 4)
            if (part == 6) require(fields.first() == "[${i+1}]" && fields.first() in passage)
            SetQuestion(fields.first(), fields.slice(1..4), fields[5].single(), fields.last())
        }
        add(PracticeSet(size, part, title, passage.replace("~", "\n"), questions))
    }
}

fun Coach.submitSet(item: PracticeSet, picks: String): Coach {
    if (drafts[item.id] != picks) return this
    return copy(drafts = drafts - item.id, log = log + item.results(picks))
}
