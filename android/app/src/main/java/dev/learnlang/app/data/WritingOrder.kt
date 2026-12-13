package dev.learnlang.app.data

/** Closed exercise. Free typing has its own accepted paraphrases and uncertainty policy. */
internal data class OrderModel(val parts: List<Int>, val sentence: String, val why: String)

internal fun WritingTask.orderModels(): List<OrderModel> {
    val direct = chunks.indices.toList()
    val front = listOf(chunks.lastIndex) + direct.dropLast(1)
    val tail = chunks.last().text
    val request = id.startsWith("request-")
    fun model(parts: List<Int>, why: String): OrderModel {
        val sentence = parts.joinToString(" ") { chunks[it].text }.replaceFirstChar { it.uppercase() } +
            if (request) "?" else "."
        return OrderModel(parts, sentence, why)
    }
    return when {
        request -> listOf(
            model(direct, "please 放在句尾，讓請求更客氣。"),
            model(listOf(0, chunks.lastIndex, 1, 2), "please 放在 you 和動詞 ${chunks[1].text} 之間，表示禮貌。動詞仍用原形。"),
            model(front, "please 也能放在整個請求的開頭，後面再接 could you。"))
        id.startsWith("reason-") -> listOf(
            model(direct, "先說做了什麼，再用 because of 說明原因。"),
            model(front, "「$tail」整段移到句首，先交代原因，再說做了什麼。"))
        else -> listOf(
            model(direct, "「$tail」放在句尾，補充動作發生的時間。"),
            model(front, "「$tail」是時間片語。整段放在句首或句尾都可以。"))
    }
}

internal fun WritingTask.orderMatch(draft: WritingDraft): OrderModel? {
    if (draft.task != id || draft.mode !in 1..2) return null
    val tiles = tiles(draft.mode == 2)
    if (draft.order.sorted() != tiles.indices.toList()) return null
    val selected = draft.order.map { tiles[it].text }
    return orderModels().firstOrNull { model ->
        model.parts.flatMap { i ->
            if (draft.mode == 2) chunks[i].text.split(" ") else listOf(chunks[i].text)
        } == selected
    }
}

/** Derive both what is graded and what is displayed from the same immutable snapshot. */
internal fun WritingTask.evaluate(draft: WritingDraft): WritingDraft? {
    if (draft.task != id || draft.mode !in 0..2 || draft.feedback.isNotEmpty()) return null
    val text: String
    val verdict: String
    if (draft.mode == 0) {
        text = draft.text.trim()
        if (text.isEmpty()) return null
        verdict = grade(text)
    } else {
        val tiles = tiles(draft.mode == 2)
        if (draft.order.sorted() != tiles.indices.toList()) return null
        text = draft.order.joinToString(" ") { tiles[it].text }
        verdict = if (orderMatch(draft) != null) "ok" else "error"
    }
    return draft.copy(first = draft.first.ifEmpty { verdict }, firstText = draft.firstText.ifEmpty { text },
                      submitted = text, feedback = verdict)
}
