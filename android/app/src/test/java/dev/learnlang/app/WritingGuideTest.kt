package dev.learnlang.app

import dev.learnlang.app.data.*
import org.junit.Assert.*
import org.junit.Test
import kotlinx.serialization.encodeToString
import dev.learnlang.app.ui.lessons
import dev.learnlang.app.ui.practice

class WritingGuideTest {
    @Test fun grammarQuestionsHaveDistinctPromptsAndFeedback() {
        val bank = lessons.flatMap { it.practice().also { set -> assertEquals(4,set.size) } }
        assertEquals(48, bank.map { it.stem }.distinct().size)
        bank.forEach {
            assertTrue("____" in it.stem && it.why.isNotBlank())
            assertEquals(2,it.options.distinct().size)
            assertTrue(it.answer in it.options)
        }
        val c = Coach(lessonResults=mapOf("被動語態" to listOf(false,true,true)))
        assertEquals(c, AppJson.decodeFromString<Coach>(AppJson.encodeToString(c)))
    }

    @Test fun explainOnlyReviewedMistakes() {
        for (q in writingBank) {
            assertEquals(q.wrongPart to q.rightPart, q.correction(q.mistake))
            assertTrue(q.guide().why.isNotBlank())
            q.answers.forEach { assertNull(q.correction(it)) }
        }
        val q = writingBank.first { it.id == "past-0" }
        assertEquals("send" to "sent", q.correction("Yesterday, I send the invoice."))
        assertNull(q.correction("Yesterday, I did send the invoice."))
        assertNull(q.correction("I did not send the invoice yesterday."))
    }

    @Test fun reorderEitherDirection() {
        for (q in writingBank) for (mode in 1..2) {
            val tiles = q.tiles(mode == 2)
            for (model in q.answers.take(2)) {
                val available = tiles.indices.toMutableList()
                var text = normalizeWriting(model)
                val order = mutableListOf<Int>()
                while (text.isNotEmpty()) {
                    val id = available.first { (text+" ").startsWith(tiles[it].text.lowercase()+" ") }
                    available.remove(id)
                    order.add(id)
                    text = text.drop(tiles[id].text.length).trim()
                }
                val swapped = order.toMutableList()
                java.util.Collections.swap(swapped, swapped.lastIndex-1, swapped.lastIndex)
                val draft = WritingDraft(q.id,mode=mode,order=swapped,feedback="check")
                val hint = requireNotNull(q.orderHint(draft))
                assertEquals(order.size-2, hint.keep)
                assertEquals(tiles[order[hint.keep]].text,hint.suggested)
                assertEquals(model,hint.model)
                assertNull(q.orderHint(draft.copy(order=order,feedback="ok")))
                assertNull(q.orderHint(draft.copy(mode=0)))
            }
        }
    }
}
