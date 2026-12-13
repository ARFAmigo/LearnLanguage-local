package dev.learnlang.app

import dev.learnlang.app.data.*
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class InsightsTest {
    private val today = LocalDate.parse("2026-12-13")
    private val old = ResultLog("2026-12-06", 5, "時間介系詞", false)
    private val recent = ResultLog(today.toString(), -1000, "簡短對話", false)

    @Test fun firstAttemptsOnly() {
        val c = Coach(log=listOf(old, old.copy(day=recent.day,correct=true), recent))
        assertEquals(listOf(recent), c.week(today).fresh)
        assertTrue(c.week(today).repeats.single().correct)
        assertEquals(listOf(old), c.week(today.minusDays(7)).fresh)
        assertNull(c.focus(today,true))  // one question is not enough evidence to recommend a whole set
        val three = c.copy(log = c.log + recent.copy(id = -1010, correct = true) + recent.copy(id = -1020, correct = true))
        assertEquals("簡短對話", three.focus(today,true)?.skill)
        assertNull(three.focus(today,false))
        assertNull(three.copy(log=three.log+recent.copy(correct=true)).focus(today,true))
    }

    @Test fun supplementCompatibility() {
        val json = """{"id":100,"part":2,"title":"試題","passage":"Where?","questions":[{"text":"Where?","choices":["Here","Now","Two"],"key":"A","note":"地點"}]}"""
        val item = AppJson.decodeFromString<PracticeSet>(json)
        assertEquals('A',item.questions.single().key)
        val c = Coach(log = listOf(ResultLog(today.minusDays(1).toString(),audioLogId(100),"聽力應答",false)))
        assertEquals(listOf(100,0,1), c.audioOrder(listOf(0,1,100)))
        assertTrue(audioLogId(100) != audioLogId(0))
    }
}
