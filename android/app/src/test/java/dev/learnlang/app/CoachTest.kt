package dev.learnlang.app

import dev.learnlang.app.data.*
import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class CoachTest {
    private val day = "2026-12-13"
    private val packs = (1..6).map {
        Pack(it, "test-$it", "en-toeic", "part5", title = if (it%2==1) "詞性" else "文法",
             passage = "", questions = listOf(Question(it,1,"form_cloze","____",emptyList(),"A","")))
    }

    @Test fun part5FocusUsesFirstAttemptsAndEnoughEvidence() {
        val history = listOf(ResultLog(day,1,"詞性",false),ResultLog(day,3,"詞性",false),ResultLog(day,5,"詞性",true),
            ResultLog(day,2,"文法",true,true),ResultLog(day,4,"文法",true),ResultLog(day,6,"文法",true))
        val state = AppState(part5Items=packs, answers=history.associate { it.id to "A" }, coach=Coach(log=history))
        val focus = requireNotNull(state.part5Focus())
        assertEquals("詞性",focus.rate.name)
        assertEquals(3,focus.latest?.id)
        assertEquals(listOf(1,3,5),focus.questions)
        // redoing a missed question correctly does not erase the miss
        val redo = state.copy(coach=Coach(log=history+ResultLog(day,3,"詞性",true)))
        assertEquals("詞性",redo.part5Focus()?.rate?.name)
        assertEquals(1,redo.part5Focus()?.rate?.hits)
        // a reported question leaves 2 詞性 questions: too few to recommend, so 文法 is next
        val reported = state.copy(coach=Coach(log=history,reports=mapOf(1 to "壞題")))
        assertEquals("文法",reported.part5Focus()?.rate?.name)
        assertNull(reported.copy(coach=reported.coach.copy(blocked=setOf(2))).part5Focus())
    }

    @Test fun oneMissIsNotYetAWeakness() {
        val history = listOf(ResultLog(day,1,"詞性",false))
        val state = AppState(part5Items=packs, answers=mapOf(1 to "A"), coach=Coach(log=history))
        assertNull(state.part5Focus())
        assertTrue(SkillRate("A",0,1).priority < SkillRate("B",3,6).priority)
    }

    @Test fun pauseShiftsEnd() {
        for (length in listOf(30,60,90)) {
            val c = Coach(start = day, days = length, paused = "2026-12-14")
            val dates = c.resume(LocalDate.parse("2026-12-17")).calendar()
            assertEquals(length, dates.size)
            assertEquals("2026-12-17", dates[1].toString())
            assertEquals(LocalDate.parse(day).plusDays(length+2L), dates.last())
        }
    }

    @Test fun reportsAndServerBlocks() {
        val c = Coach(reports = mapOf(1 to "雙解"), blocked = setOf(3),
            log = listOf(ResultLog(day,1,"詞性",false)))
        val s = AppState(part5Items = packs, coach = c)
        assertEquals(listOf(2,4,5,6), s.practiceIds(false,5))
        assertTrue(c.weak().isEmpty())
        assertEquals(c, AppJson.decodeFromString<Coach>(AppJson.encodeToString(Coach.serializer(), c)))
    }

    @Test fun weakAndRetry() {
        val c = Coach(log = listOf(ResultLog(day,1,"詞性",true,true)))
        val s = AppState(part5Items = packs, answers = mapOf(1 to "A"), coach = c)
        assertEquals(3, s.practiceIds(true,3).first())
        assertTrue(c.copy(log = c.log+ResultLog(day,1,"詞性",true)).weak().isEmpty())
        assertEquals(3, s.copy(answers = (1..6).associateWith { "A" }).practiceIds(false,3).size)
    }
}
