package dev.learnlang.app

import dev.learnlang.app.data.*
import dev.learnlang.app.ui.lessons
import dev.learnlang.app.ui.phrases
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class PracticeUiTest {
    @Test fun phoneInventoryCountsOnce() {
        val sets = readSets(File("src/main/assets/sets.txt").readLines())
        val log = listOf(-1,-1,-1000,-1001).map { ResultLog("2026-12-13", it, "練習", true) }
        val shelves = AppState(coach=Coach(log=log)).inventory(sets,15)
        assertEquals(54,shelves.sumOf { it.total })
        assertEquals(51,shelves.sumOf { it.remaining })
        assertEquals(7,shelves.first { it.part==3 }.remaining)
    }

    @Test fun hideRetiredAndIncludeNew() {
        val items = (1..3).map { Pack(it,"p$it","en-toeic","part5",passage="",questions=listOf(
            Question(it,1,"form_cloze","____",emptyList(),"A",""))) }
        val c = Coach(blocked=setOf(2),reports=mapOf(3 to "雙解"))
        val shelf = AppState(coach=c,part5Items=items,answers=mapOf(1 to "A")).inventory(emptyList(),0)
            .first { it.part == 5 }
        assertEquals(1,shelf.total)
        assertEquals(0,shelf.remaining)
    }

    @Test fun lessonAndPhrases() {
        assertEquals(12,lessons.distinctBy { it.title }.size)
        assertTrue(lessons.all { "____" in it.prompt && it.answer.isNotBlank() })
        assertEquals(listOf("Hello, Mr. Chen.", "Can we meet?", "Yes!"),
            phrases("Hello, Mr. Chen. Can we meet?\nYes!"))
    }
}
