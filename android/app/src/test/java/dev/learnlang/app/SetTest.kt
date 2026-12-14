package dev.learnlang.app

import dev.learnlang.app.data.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class SetTest {
    @Test fun reviewedBank() {
        val sets = readSets(File("src/main/assets/sets.txt").readLines())
        assertEquals(mapOf(3 to 3,4 to 3,6 to 3,7 to 3), sets.groupingBy { it.part }.eachCount())
        assertEquals(39, sets.sumOf { it.questions.size })
        for (set in sets) {
            if (set.audio) assertTrue(File("src/main/res/raw/set_${set.id}.wav").length() > 900000)
            val picks = set.questions.joinToString("") { it.key.toString() }
            val c = Coach(drafts = mapOf(set.id to picks)).submitSet(set, picks)
            assertEquals(set.questions.size, c.log.size)
            assertTrue(c.log.all { it.correct })
            assertTrue(c.weak().isEmpty())
            assertEquals(c, c.submitSet(set, picks))
        }
    }
}
