package dev.learnlang.app

import dev.learnlang.app.data.*
import java.time.LocalDate
import kotlinx.serialization.encodeToString
import org.junit.Assert.*
import org.junit.Test

class WritingTest {
    private val today = LocalDate.of(2026,12,13)
    private fun log(id: String, result: String, days: Long = 0) =
        WritingLog(id, today.minusDays(days).toString(), "ok", result, 0, 15)

    @Test fun authoredTasks() {
        assertEquals(40, writingBank.map { it.id }.distinct().size)
        for (q in writingBank) {
            assertTrue(q.tips.all { it.zh in q.zh })
            assertTrue(q.answers.distinct().size >= 2)
            q.answers.forEach { assertEquals("ok",q.grade(it)) }
            assertEquals("error", q.grade(q.mistake))
            assertEquals("ok",q.grade(q.chunks.joinToString(" ") { it.text }))
            assertEquals(q.chunks.size, q.tiles(false).size)
            assertEquals(q.chunks.flatMap { it.text.split(" ") }.sorted(), q.tiles(true).map { it.text }.sorted())
        }
    }

    @Test fun openAnswersAreNotMarkedWrong() {
        val q = writingBank.first { it.id == "past-2" }
        assertEquals("check",q.grade("I did not eat lunch with my colleague yesterday."))
        assertEquals("ok",q.grade("Yesterday, I ate lunch with my colleague."))
        assertEquals("ok",q.grade("I had lunch with my coworker yesterday!"))
        assertEquals("error",q.grade("I eat lunch with my colleague yesterday."))
    }

    @Test fun noFalseSoloCredit() {
        val clean = WritingDraft("past-0", text="I", first="ok",feedback="ok")
        assertEquals("solo",clean.outcome())
        assertEquals("hint",clean.reveal("寄出",1).outcome())
        val d = clean.switch(1).switch(0)
        assertEquals("sort",d.outcome())
        assertEquals("I", d.text)
        assertEquals("fixed",d.copy(first="error").outcome())
        assertEquals("check",clean.copy(feedback="check").outcome())
        assertEquals(d, AppJson.decodeFromString<WritingDraft>(AppJson.encodeToString(d)))
    }

    @Test fun newContextAfterTwoDays() {
        val c = Coach(writing=listOf(log("past-0","hint",2)))
        assertEquals("past-1", c.nextWriting(today,emptySet()).id)
        assertFalse(c.nextWriting(today.minusDays(1),emptySet()).id.startsWith("past"))
        assertEquals("habit-0",Coach().nextWriting(today,setOf("email")).id)
    }

    @Test fun plansAndSyncAreSeparate() {
        val old = AppJson.decodeFromString<Coach>("{}")
        val c = old.copy(start=today.toString(),writing=listOf(log("past-0","sort")))
        assertEquals(1,c.plan(today).first().credited)
        assertTrue(c.week(today).fresh.isEmpty())
        assertFalse(AppJson.encodeToString(SyncRequest(writing=c.writing)).contains("submitted"))
    }
}
