package dev.learnlang.app

import dev.learnlang.app.data.*
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

/** Today's three steps (#4). */
class TodayTest {
    private val start = LocalDate.of(2026, 12, 1)
    private val even = start.plusDays(10)  // day index 10: writing day
    private val odd = start.plusDays(11)   // day index 11: review day
    private fun log(day: LocalDate, id: Int, correct: Boolean = true, unsure: Boolean = false) =
        ResultLog(day.toString(), id, if (id < 0) "聽力應答" else "介系詞", correct, unsure)

    @Test fun wordStepIsCappedAndSkippedWhenNothingIsDue() {
        val c = Coach(start = start.toString())
        val steps = c.todaySteps(even, wordsDue = 12, wordsReviewed = 0)
        assertEquals(WORD_STEP_MAX, steps[0].target)
        assertFalse(steps[0].complete)
        assertTrue(c.todaySteps(even, 7, 5)[0].complete)
        val none = c.todaySteps(even, 0, 0)[0]
        assertTrue(none.skipped && none.complete)
    }

    @Test fun lastStepAlternatesBetweenWritingAndReview() {
        val c = Coach(start = start.toString())
        assertEquals(StepKind.Writing, c.todaySteps(even, 0, 0)[2].kind)
        assertEquals(StepKind.Review, c.todaySteps(odd, 0, 0)[2].kind)
    }

    @Test fun lookingAtTheAnswerDoesNotCompleteWriting() {
        val looked = Coach(start = start.toString(), writing = listOf(WritingLog("past-0", even.toString(), "show", "review", 5, 10)))
        assertFalse(looked.todaySteps(even, 0, 0)[2].complete)
        val wrote = looked.copy(writing = looked.writing + WritingLog("habit-0", even.toString(), "ok", "solo", 0, 30))
        assertTrue(wrote.todaySteps(even, 0, 0)[2].complete)
    }

    @Test fun mainStepFollowsThePlanAndCountsEachQuestionOnce() {
        val c = Coach(start = start.toString(), minutes = 10)
        val (listen, read) = c.targets(11, false)
        val logs = (1..read).map { log(odd, it) } + (1..listen).map { log(odd, -1 - it) } + log(odd, 1)
        val steps = c.copy(log = logs).todaySteps(odd, 0, 0)
        assertEquals(listen + read, steps[1].target)
        assertTrue(steps[1].complete)
        val short = c.copy(log = logs.drop(1).dropLast(1)).todaySteps(odd, 0, 0)
        assertFalse(short[1].complete)
    }

    @Test fun reviewStepNeedsAWrongAnswerOrIsSkipped() {
        val base = Coach(start = start.toString(), minutes = 5)
        val (listen, read) = base.targets(11, false)
        val allRight = (1..read).map { log(odd, it) } + (1..listen).map { log(odd, -1 - it) }
        val clean = base.copy(log = allRight).todaySteps(odd, 0, 0)
        assertTrue(clean[2].skipped && clean.allDone())
        val oneWrong = base.copy(log = allRight + log(odd, 99, correct = false))
        val steps = oneWrong.todaySteps(odd, 0, 0)
        assertFalse(steps[2].complete)
        assertEquals(99, oneWrong.reviewCandidates(odd).first().id)
        assertTrue(oneWrong.copy(reviewedDays = setOf(odd.toString())).todaySteps(odd, 0, 0).allDone())
    }

    @Test fun lightDayIsSmallerAndSkipsTheLastStep() {
        val c = Coach(start = start.toString(), light = setOf(odd.toString()))
        val steps = c.todaySteps(odd, 0, 0)
        assertEquals(3, steps[1].target)
        assertTrue(steps[2].skipped)
    }

    @Test fun summaryCountsFirstTriesAndFixes() {
        val yesterday = odd.minusDays(1)
        val c = Coach(start = start.toString(), log = listOf(
            log(yesterday, 1, correct = false),                       // first try yesterday
            log(odd, 1, correct = true),                              // fixed today
            log(odd, 2, correct = true), log(odd, 3, correct = false), log(odd, 4, correct = true, unsure = true),
        ))
        val s = c.todaySummary(odd)
        assertEquals(4, s.answered)
        assertEquals(3, s.firstTotal)
        assertEquals(1, s.firstTry)   // 2 only: 3 is wrong, 4 was a lucky guess
        assertEquals(1, s.fixed)
    }

    @Test fun activeDaysCountsTheLastSevenDaysOnly() {
        val c = Coach(start = start.toString(), log = listOf(log(odd, 1), log(odd, 2), log(odd.minusDays(3), 3),
            log(odd.minusDays(7), 4)), writing = listOf(WritingLog("habit-0", odd.minusDays(1).toString(), "ok", "solo", 0, 30)))
        assertEquals(4, c.activeDays(odd, listOf(odd.minusDays(6).toString())))
    }

    @Test fun weeklyComparisonShowsCountsWhenThereAreFewQuestions() {
        fun rows(n: Int, right: Int) = (1..n).map { log(odd, it, correct = it <= right) }
        val small = Weekly(rows(5, 4), emptyList()).change(Weekly(rows(5, 3), emptyList()))
        assertEquals("上週 3/5、本週 4/5，多答對 1 題。題數少，先看題數就好。", small)
        val big = Weekly(rows(20, 15), emptyList()).change(Weekly(rows(20, 10), emptyList()))
        assertTrue(big.contains("百分點"))
    }
}
