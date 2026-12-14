package dev.learnlang.app

import dev.learnlang.app.data.*
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BasicsTest {
    private val day0 = LocalDate.of(2026, 12, 15)
    private val coach = Coach(start = day0.toString())

    private fun write(task: String, day: LocalDate, result: String = "solo", first: String = "ok") =
        WritingLog(task, day.toString(), first, result, 0, 60)

    @Test fun oldSavesStillLoad() {
        val old = AppJson.decodeFromString<Coach>("""{"target":700,"reviewedDays":["2026-12-01"]}""")
        assertEquals(StudyFocus.TOEIC, old.studyFocus)
        assertTrue(old.basics.isEmpty())
        assertEquals(700, old.target)
    }

    @Test fun eightDaysGiveEightDifferentUsages() {
        var c = coach
        val topics = (0 until 8).map { i ->
            val day = day0.plusDays(i.toLong())
            val topic = c.basicsTopic(day)
            c = c.copy(basics = c.basics + BasicsLog(day.toString(), 2, c.basicsTasks(day).first.id))
            topic
        }
        assertEquals(8, topics.toSet().size)
        assertEquals(BASICS_TOPICS.first(), topics.first())
    }

    @Test fun aMissedDayDoesNotSkipAUsage() {
        val c = coach.copy(basics = listOf(BasicsLog(day0.toString(), 2, "habit-0")))
        assertEquals(BASICS_TOPICS[1], c.basicsTopic(day0.plusDays(5)))
        assertEquals("the usage stays the same all day", BASICS_TOPICS[0], c.basicsTopic(day0))
    }

    @Test fun listenAndWriteAreTwoSentencesOfTodaysUsage() {
        for (i in 0 until 10) {
            val day = day0.plusDays(i.toLong())
            val (listen, write) = coach.basicsTasks(day)
            assertNotEquals(listen.id, write.id)
            assertEquals(coach.basicsTopic(day), listen.id.substringBefore('-'))
            assertEquals(coach.basicsTopic(day), write.id.substringBefore('-'))
            assertTrue(writingBank.any { it.id == write.id })
        }
    }

    @Test fun todaysChoicesAreKept() {
        val (listen, write) = coach.basicsTasks(day0)
        val c = coach.copy(basics = listOf(BasicsLog(day0.toString(), 2, listen.id)),
                           writing = listOf(write(write.id, day0)))
        assertEquals(listen.id to write.id, c.basicsTasks(day0).let { it.first.id to it.second.id })
    }

    @Test fun writingStepNeedsTodaysUsageAndMoreThanTheAnswer() {
        val (_, write) = coach.basicsTasks(day0)
        val other = writingBank.first { it.id.substringBefore('-') != write.id.substringBefore('-') }
        fun done(c: Coach) = c.basicsSteps(day0, 0, 0)[2].complete
        assertFalse(done(coach.copy(writing = listOf(write(other.id, day0)))))
        assertFalse(done(coach.copy(writing = listOf(write(write.id, day0, result = "review", first = "")))))
        assertTrue(done(coach.copy(writing = listOf(write(write.id, day0, result = "hint")))))
    }

    @Test fun switchingKeepsWhatIsDoneAndStaysThreeSteps() {
        val listen = coach.basicsTasks(day0).first
        val basicsDone = coach.copy(studyFocus = StudyFocus.BASICS, basics = listOf(BasicsLog(day0.toString(), 2, listen.id, 40)))
        val steps = basicsDone.stepsFor(day0, 0, 0)
        assertEquals(3, steps.size)
        assertTrue(steps[1].complete)
        // switch to TOEIC: the finished listening step stays, the rest follow TOEIC
        val toeic = basicsDone.copy(studyFocus = StudyFocus.TOEIC).stepsFor(day0, 0, 0)
        assertEquals(3, toeic.size)
        assertEquals(StepKind.Listen, toeic[1].kind)
        assertTrue(toeic[1].complete)
        assertFalse(toeic[2].kind == StepKind.Listen)
    }

    @Test fun aSkippedStepDoesNotCarryOver() {
        val skipped = coach.copy(studyFocus = StudyFocus.BASICS, basics = listOf(BasicsLog(day0.toString(), 2, skipped = true)))
        assertTrue(skipped.stepsFor(day0, 0, 0)[1].skipped)
        val toeic = skipped.copy(studyFocus = StudyFocus.TOEIC).stepsFor(day0, 0, 0)
        assertEquals(StepKind.Main, toeic[1].kind)
    }

    @Test fun trialShowsTimeAndWhereItStopped() {
        val (listen, write) = coach.basicsTasks(day0)
        val c = coach.copy(basics = listOf(BasicsLog(day0.toString(), 2, listen.id, 50), BasicsLog(day0.toString(), 3, write.id)),
                           writing = listOf(write(write.id, day0, result = "hint").copy(seconds = 120)))
        val row = c.basicsTrial(day0).single()
        assertEquals(170, row.seconds)
        assertTrue(row.stuck.isEmpty())
        assertEquals("用提示", row.help)
        val next = day0.plusDays(1)
        val c2 = c.copy(basics = c.basics + BasicsLog(next.toString(), 2, skipped = true))
        assertEquals(listOf("跳過聽讀", "沒寫"), c2.basicsTrial(next).first().stuck)
    }

    @Test fun freshSentencesCountOnlyNewSentencesAfterAGap() {
        val logs = listOf(
            write("past-0", day0),                                      // first ever: no earlier practice
            write("past-1", day0.plusDays(1)),                          // only one day later: not counted
            write("past-2", day0.plusDays(4)),                          // new, 3 days later, solo: counted, right
            write("past-0", day0.plusDays(8)),                          // the same sentence again: not counted
            write("past-3", day0.plusDays(12), result = "hint", first = "error"), // counted, not solo
        )
        assertEquals(FreshSentences(tried = 2, solo = 1), coach.copy(writing = logs).freshSentences())
    }

    @Test fun aBasicsListeningDayCountsAsActive() {
        val c = coach.copy(basics = listOf(BasicsLog(day0.toString(), 2, "habit-0", 30)))
        assertEquals(1, c.activeDays(day0))
        assertEquals(0, coach.copy(basics = listOf(BasicsLog(day0.toString(), 2, skipped = true))).activeDays(day0))
    }
}
