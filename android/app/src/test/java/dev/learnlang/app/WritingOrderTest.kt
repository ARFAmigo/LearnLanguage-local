package dev.learnlang.app

import dev.learnlang.app.data.*
import org.junit.Assert.*
import org.junit.Test

class WritingOrderTest {
    @Test fun pleaseBeforeConfirmKeepsLearnersOrder() {
        val q = writingBank.first { it.id == "request-0" }
        for (mode in 1..2) {
            val tiles = q.tiles(mode == 2)
            val model = "Could you please confirm the address?"
            val ids = tiles.indices.sortedBy { model.lowercase().indexOf(tiles[it].text) }
            val result = requireNotNull(q.evaluate(WritingDraft(q.id,mode=mode,order=ids,help=4)))
            val match = requireNotNull(q.orderMatch(result))
            assertEquals("ok",result.feedback)
            assertEquals(model,match.sentence)
            assertEquals(listOf(0,3,1,2),match.parts)
            assertTrue("confirm" in match.why)
        }
    }

    private fun permutations(ids: List<Int>): List<List<Int>> =
        if (ids.isEmpty()) listOf(emptyList()) else ids.flatMap { i -> permutations(ids - i).map { listOf(i) + it } }

    @Test fun allChunkOrdersAndEveryWordSwap() {
        for (q in writingBank) for (mode in 1..2) {
            val tiles = q.tiles(mode == 2)
            val start = WritingDraft(q.id,text=q.answers.first()).switch(mode)
            fun verify(ids: List<Int>) {
                val text = ids.joinToString(" ") { tiles[it].text }
                val allowed = q.answers.any { normalizeWriting(it) == normalizeWriting(text) }
                val result = requireNotNull(q.evaluate(start.copy(order=ids)))
                assertEquals(text, result.submitted)
                assertEquals(text, if (allowed) "ok" else "error",result.feedback)
                assertEquals(text, allowed, q.orderHint(result) == null)
                assertEquals(text, if (allowed) "sort" else "review",result.outcome())
            }
            if (mode == 1) permutations(tiles.indices.toList()).forEach(::verify)
            else for (answer in q.answers) {
                val words = normalizeWriting(answer).split(" ")
                val keys = tiles.indices.toMutableList()
                if (words.sorted()!=tiles.map { it.text.lowercase() }.sorted()) continue
                val ids = words.map { word -> keys.first { tiles[it].text.lowercase() == word }.also { keys.remove(it) } }
                verify(ids)
                for (i in ids.indices) for (j in i+1 until ids.size)
                    verify(ids.toMutableList().also { java.util.Collections.swap(it,i,j) })
            }
        }
    }

    @Test fun retryPreservesFirstErrorAndDoesNotUseOtherMode() {
        val q = writingBank.first()
        val tiles = q.tiles(false)
        val ids = q.chunks.map { tiles.indexOf(it) }
        val d = WritingDraft(q.id,text=q.answers.first()).switch(1)
        assertNull(q.evaluate(d.copy(order=ids.dropLast(1))))
        assertNull(q.evaluate(d.copy(order=ids.dropLast(1)+ids.first())))
        val wrong = requireNotNull(q.evaluate(d.copy(order=ids.reversed())))
        assertEquals("error",wrong.first)
        val retry = requireNotNull(q.evaluate(wrong.copy(feedback="",order=ids)))
        assertEquals("fixed",retry.outcome())
        assertEquals("error",retry.first)
        assertEquals("ok",retry.feedback)
        assertNull(q.evaluate(retry))
    }
}
