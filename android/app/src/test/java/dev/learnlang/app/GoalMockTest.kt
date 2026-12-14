package dev.learnlang.app

import dev.learnlang.app.data.*
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import kotlin.random.Random

/** Custom target score, score-based plan split, and the mock test paper. */
class GoalMockTest {
    private val today = LocalDate.of(2026, 12, 20)
    private val start = today.minusDays(10).toString()

    private fun dailyTotal(c: Coach, day: Int) = c.targets(day, false).let { it.first + it.second }

    @Test fun weakerSectionGetsMoreItemsButTheTotalStays() {
        val base = Coach(start = start, minutes = 10)
        val weakListening = base.withScore(ScoreRecord(today.toString(), 500, 200, 300), today)
        val weakReading = base.withScore(ScoreRecord(today.toString(), 500, 300, 200), today)
        val (l0, _) = base.targets(0, false)
        assertTrue(weakListening.targets(0, false).first > l0)
        assertTrue(weakReading.targets(0, false).first < l0)
        assertEquals(dailyTotal(base, 0), dailyTotal(weakListening, 0))
        assertEquals(0, base.withScore(ScoreRecord(today.toString(), 600, 300, 300), today).listeningShift(today))
    }

    @Test fun changingTheGoalKeepsPastDays() {
        val c = Coach(start = start, minutes = 10)
        val yesterday = today.minusDays(1)
        val before = c.plan(today).first { it.date == yesterday }
        val changed = c.withScore(ScoreRecord(today.toString(), 400, 150, 250), today).withTarget(800, today)
        val after = changed.plan(today).first { it.date == yesterday }
        assertEquals(before.listen to before.read, after.listen to after.read)
        assertEquals(800, changed.target)
    }

    @Test fun adviceIsHonestAboutLargeGaps() {
        val c = Coach(start = start, minutes = 10, target = 900)
        assertTrue(c.goalAdvice(today).detail.contains("還沒有成績"))
        val far = c.withScore(ScoreRecord(today.toString(), 450, 200, 250), today).goalAdvice(today)
        assertTrue(far.detail.contains("差距很大"))
        assertTrue(far.detail.contains("不是分數預測"))
        assertFalse(validTotal(995)); assertFalse(validSection(500)); assertTrue(validSection(495))
    }

    @Test fun recentMockShiftsOnlyWhenThereIsNoSectionScore() {
        val mock = MockRecord(today.toString(), "MINI", listOf(PartScore(2, 2, 10), PartScore(5, 9, 10)))
        val c = Coach(start = start).withMock(mock, today)
        assertEquals(1, c.listeningShift(today))
        val scored = c.withScore(ScoreRecord(today.toString(), 600, 300, 300), today)
        assertEquals(0, scored.listeningShift(today))
    }

    private val part2 = (0 until 8).map { Part2Source(it, "Q$it", listOf("a", "b", "c"), 'A', "", "track:$it") }
    private val sets = listOf(3, 4, 6, 7).mapIndexed { i, part ->
        PracticeSet(i, part, "S$i", "passage",
            List(if (part == 6) 4 else 3) { SetQuestion("q$it", listOf("w", "x", "y", "z"), 'B', "n") }, "test")
    }
    private val part5 = (1..12).map { id ->
        Part5Source(Question(id, 1, "part5", "Stem $id ____.", listOf("a", "b", "c", "d").map { Option(it, "", "") },
            "C", "因為…"), "詞性")
    }

    @Test fun miniMockHasNoPart1AndNumbersRunInOrder() {
        val exam = buildMock(MockKind.MINI, part2, sets, part5, Coach(), emptySet(), Random(1))
        val qs = exam.questions
        assertEquals((1..qs.size).toList(), qs.map { it.no })
        assertEquals(listOf(2, 3, 4), exam.listening.map { it.part }.distinct())
        assertEquals(listOf(5, 6, 7), exam.reading.map { it.part }.distinct())
        assertTrue(qs.none { it.part == 1 })
        assertEquals(5 + 3 + 3, exam.listeningCount)
        assertEquals(10 + 4 + 3, exam.readingCount)
        assertEquals(exam.readingCount * READING_SECONDS_PER_QUESTION, exam.readingSeconds)
        assertTrue(exam.listening.filter { it.part == 2 }.all { it.questions.single().choices.size == 3 })
    }

    @Test fun unseenQuestionsComeFirstAndSeenOnesAreCounted() {
        val seen = Coach(log = (0 until 5).map { ResultLog("2026-12-01", audioLogId(it), "聽力應答", true) })
        val exam = buildMock(MockKind.MINI, part2, sets, part5, seen, emptySet(), Random(2))
        val ids = exam.listening.filter { it.part == 2 }.map { it.questions.single().logId }
        // 5 Part 2 items needed, only 3 unseen (5, 6, 7): all 3 are used, plus 2 seen ones
        assertTrue((5 until 8).all { audioLogId(it) in ids })
        assertEquals(2, exam.previouslySeen)
        // only 5 Part 2 items left, all seen, plus 2 answered Part 5 items among 12: 5 + 0 = 5 seen
        val small = buildMock(MockKind.MINI, part2.take(5), sets, part5, seen, setOf(1, 2), Random(3))
        assertEquals(5, small.previouslySeen)
    }

    @Test fun gradingCountsOnlyAnsweredQuestionsInTheLog() {
        val exam = buildMock(MockKind.MINI, part2, sets, part5, Coach(), emptySet(), Random(4))
        val qs = exam.questions
        val picks = mapOf(qs[0].no to qs[0].key, qs[1].no to 'C', qs.last().no to qs.last().key)
        val scores = exam.partScores(picks)
        assertEquals(2, scores.sumOf { it.correct })
        assertEquals(qs.size, scores.sumOf { it.total })
        assertEquals(3, exam.logs(picks, "2026-12-20").size)
        val record = exam.record(picks, "2026-12-20", 120)
        assertEquals(exam.listeningCount, record.section(true).second)
        val p5 = exam.reading.first { it.part == 5 }.questions.first()
        assertEquals(mapOf(p5.part5Id!! to "C"), exam.part5Answers(mapOf(p5.no to 'C')))
    }
}
