package dev.learnlang.app

import dev.learnlang.app.data.PracticeSet
import dev.learnlang.app.data.ResultLog
import dev.learnlang.app.data.unfinishedFirst
import org.junit.Assert.assertEquals
import org.junit.Test

class SetOrderTest {
    private fun set(id: Int) = PracticeSet(id, 6, "t$id", "p", emptyList())
    private fun done(id: Int) = ResultLog("2026-12-15", -1000 - id * 10, "段落填空", true)

    @Test fun unfinishedSetsComeFirst() {
        val sets = listOf(set(1), set(2), set(3), set(100), set(101))
        val log = listOf(done(1), done(1), done(2), done(100))
        val order = sets.unfinishedFirst(log, mapOf(2 to "A---")).map { it.id }
        // begun (2), never done (3, 101), done once (100), done twice (1)
        assertEquals(listOf(2, 3, 101, 100, 1), order)
    }

    @Test fun nothingDoneKeepsTheOrder() {
        val sets = listOf(set(3), set(1), set(2))
        assertEquals(listOf(3, 1, 2), sets.unfinishedFirst(emptyList(), emptyMap()).map { it.id })
    }
}
