package dev.learnlang.app

import dev.learnlang.app.data.*
import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class PlanTest {
    private val first = LocalDate.parse("2026-12-13")
    private val base = Coach(start = first.toString())

    @Test fun dayMixAndBoost() {
        for (n in listOf(30,60,90)) {
            val plan = base.copy(days=n).plan(first)
            assertEquals(n, plan.size)
            assertEquals(3, plan[0].listen)
            assertEquals(4, plan[1].listen)
            assertEquals(4, plan[4].listen)
            assertTrue(plan.filter { it.phase==3 }.all { it.listen == 4 })
            assertTrue(plan.all { it.total == 8 })
        }
    }

    @Test fun actualWorkAndQuarantine() {
        val day = first.toString()
        val reading = List(5) { ResultLog(day, it+1, "文法", true) }
        val c = base.copy(light=setOf(day), log=reading)
        assertEquals(2, c.plan(first).first().credited)
        assertFalse(c.plan(first).first().met)
        val done = c.copy(log=reading+ResultLog(day,-1,"聽力應答",false))
        assertTrue(done.plan(first).first().met)
        assertFalse(done.copy(blocked=setOf(1,2,3,4)).plan(first).first().met)
        assertEquals(0, done.plan(first)[1].credited)
    }

    @Test fun changingPlanDoesNotRewritePast() {
        val today = first.plusDays(2)
        val c = base.adjust(30,20,today)
        assertEquals(8,c.plan(today)[1].total)
        assertEquals(15,c.plan(today)[2].total)
        val paused = c.copy(paused=today.toString())
        assertEquals(paused.resume(today.plusDays(3)).calendar(),paused.plan(today.plusDays(3)).map { it.date })
    }
}
