package dev.learnlang.app

import dev.learnlang.app.data.*
import org.junit.Assert.*
import org.junit.Test

class SkillProfileTest {
    @Test fun evidenceChangesPractice() {
        val names = listOf("A","B","C","D")
        var c = Coach()
        c = c.answerLesson("A",0,false).answerLesson("A",0,true)
        assertEquals(1,c.grammarRate("A").n)
        assertEquals("累積中",c.grammarRate("A").label)
        c = c.answerLesson("A",1,true).answerLesson("A",2,true)
        repeat(3) { c=c.answerLesson("B",it,false) }
        assertEquals("B",c.suggestLesson(names,emptyList()))
        assertEquals("加強",c.grammarRate("B").label)
        assertEquals("C",c.suggestLesson(names,listOf("B","A")))
        repeat(12) { c=c.answerLesson("B",3+it,true) }
        assertEquals(4,c.grammarRate("B").n)               // one result per lesson question
        assertEquals("已熟練本課題目",c.grammarRate("B").label) // repeated rounds are not "擅長"
        assertNotEquals("B",c.suggestLesson(names,emptyList()))
    }

    @Test fun differentEvidence() {
        val c = Coach(writing = listOf("solo","hint","check").map {
            WritingLog("past-0","2026-12-13",if(it=="check") "check" else "ok",it,0,20)
        },log=listOf(ResultLog("2026-12-10",1,"文法",false),ResultLog("2026-12-11",1,"文法",true),
            ResultLog("2026-12-11",2,"文法",false)),blocked=setOf(2))
        assertEquals(SkillRate("過去式",1,2),c.writingRates().single())
        assertEquals(SkillRate("文法",0,1),c.testRates().single())  // first attempt counts, the redo does not
    }
}
