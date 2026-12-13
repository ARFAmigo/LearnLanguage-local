package dev.learnlang.app.data

/** A model sentence illustrates one way to express the idea, not every valid translation. */
data class WritingGuide(val pattern: String, val why: String, val example: String, val meaning: String)

fun WritingTask.guide(): WritingGuide {
    val parts = chunks.map { it.text }
    val verb = tips.first().lemma
    return when (id.substringBefore('-')) {
        "past" -> WritingGuide("誰 ＋ 過去式 ＋ 做了什麼 ＋ 時間",
            "看到 ${parts.last()}，先想這件事發生在什麼時候。這句在說已經做完的事，動詞 $verb 要換成過去式 ${parts[1]}。",
            "I send invoices every day. → I sent an invoice yesterday.", "我每天都寄發票。→ 我昨天寄了一張發票。")
        "habit" -> WritingGuide("誰 ＋ 現在式 ＋ 對象 ＋ 頻率",
            "${parts.last()} 表示固定的習慣。用現在簡單式時，主詞是 ${parts.first()}，所以 $verb 要變成 ${parts[1]}。",
            "I check my email. → She checks her email.", "我查看電子郵件。→ 她查看電子郵件。")
        "plan" -> WritingGuide("誰 ＋ plan to ＋ 動詞原形 ＋ 對象",
            "先說誰有計畫，再說打算做什麼。plan to 的 to 後接動詞原形，這題用 $verb。想用 -ing，可以換成 plan on 加上動名詞。",
            "We plan to travel. = We plan on traveling.", "我們打算去旅行。")
        "reason" -> WritingGuide("誰 ＋ decided to ＋ 動作 ＋ because of ＋ 原因",
            "先找原因。${parts.last().removePrefix("because of ")} 是名詞片語，前面用 because of。若用 because，後面要說出誰或什麼發生了什麼事。",
            "because of the rain = because it rained", "因為下雨。左邊接名詞，右邊接完整子句。")
        "request" -> WritingGuide("Could you ＋ 動詞原形 ＋ 對象 ＋ please？",
            "想請對方幫忙，先把 could 放在 you 前面，再接動詞原形 $verb。please 可以放在 you 後面，也可以放在句尾。",
            "Could you please wait? = Could you wait, please?", "可以請你等一下嗎？")
        "future" -> WritingGuide("誰 ＋ will ＋ 動詞原形 ＋ 對象 ＋ 時間",
            "這句說的是${parts.last()}要做的事。will 已經表示未來，所以後面直接用 $verb，即使主詞是 he 或 she 也不用加 s。",
            "She calls me every day. → She will call me tomorrow.", "她每天打給我。→ 她明天會打給我。")
        "negative" -> WritingGuide("誰 ＋ did not ＋ 動詞原形 ＋ 對象 ＋ 時間",
            "這句在說過去沒做的事。did 已經表示過去，not 表示否定，後面用原形 $verb。did not 也能縮寫成 didn't。",
            "He went home. → He didn't go home.", "他回家了。→ 他沒有回家。")
        "must" -> WritingGuide("誰 ＋ must ＋ 動詞原形 ＋ 對象 ＋ 時間",
            "must 表示「必須」。把要做的動作 $verb 直接放在 must 後面，不加 to，也不用依主詞改變動詞。",
            "She must leave. = She has to leave.", "她必須離開。換成 has to 才需要 to。")
        else -> WritingGuide(topic, note, answers.first(), zh)
    }
}

data class OrderHint(val keep: Int, val selected: String, val suggested: String, val why: String,
                     val model: String)

/** Follow the longest matching start of an approved order, including a fronted time phrase.
 *  Only compare models that can be assembled using exactly the supplied tiles. */
fun WritingTask.orderHint(draft: WritingDraft): OrderHint? {
    if (draft.mode == 0 || draft.feedback != "check") return null
    val tiles = tiles(draft.mode == 2)
    if (draft.order.sorted() != tiles.indices.toList()) return null
    val typed = draft.order.map { tiles[it].text }
    val kind = id.substringBefore('-')
    val normal = chunks.indices.toList()
    val moved = if (kind == "request") listOf(0, chunks.lastIndex, 1, 2)
                else listOf(chunks.lastIndex) + normal.dropLast(1)
    val choices = listOf(normal, moved).map { indices ->
        indices.flatMap { i ->
            val text = chunks[i].text
            (if (draft.mode == 2) text.split(" ") else listOf(text)).mapIndexed { n, token -> Triple(i,n,token) }
        }
    }
    fun prefix(row: List<Triple<Int,Int,String>>) = row.zip(typed).takeWhile { (a,b) -> a.third == b }.size
    val best = choices.maxBy(::prefix)
    val keep = prefix(best)
    val (i, offset, word) = best.getOrNull(keep) ?: return null
    val chunk = chunks[i].text
    val verb = if (kind in listOf("habit","past","request")) 1 else 2
    val why = when {
        offset > 0 -> "「$chunk」在這裡是一組。先把它接完整，再排下一段。"
        i == 0 && kind == "request" -> "禮貌請求可以先用 Could you 問對方，再接要做的動作。"
        i == 0 -> "先找做這件事的人。這句的主詞是 $chunk，接著再說做了什麼。"
        i == chunks.lastIndex && kind == "request" -> "please 用來表示客氣，可以放在 you 後面或句尾。"
        i == chunks.lastIndex && kind == "reason" -> "原因用 because of 帶出，整段可以放句首或句尾。"
        i == chunks.lastIndex -> "「$chunk」交代時間，可以整段放在句首或句尾。"
        i == 1 && verb == 2 -> "主詞後面先接「$chunk」，再接動詞原形 ${chunks[verb].text}。"
        i == verb && kind == "request" -> "Could you 是請求的開頭。即使中間有 please，接下來的動作仍用原形 $chunk。"
        i == verb && verb == 2 -> "「${chunks[1].text}」後面接動詞原形 $chunk，先說動作再說對象。"
        i == verb -> "先說做了什麼，把動詞 $chunk 放在 ${chunks.first().text} 後面，再說動作的對象。"
        else -> "「${chunks[verb].text}」是動作，後面接「$chunk」。先把動作和對象放在一起。"
    }
    return OrderHint(keep, typed[keep], word, why, answers[choices.indexOf(best)])
}
