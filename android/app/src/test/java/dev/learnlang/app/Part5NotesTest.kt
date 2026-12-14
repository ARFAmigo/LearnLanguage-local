package dev.learnlang.app

import dev.learnlang.app.data.*
import dev.learnlang.app.ui.tappableWord
import org.junit.Assert.*
import org.junit.Test

class Part5NotesTest {
    private fun pack(vararg qs: Question) = Pack(1, "p5", "en-toeic", "part5", title = "詞彙", passage = "", questions = qs.toList())
    private fun q(id: Int, zh: String? = null, meanings: List<String?> = emptyList()) =
        Question(id, 1, "form_cloze", "We value ____.", listOf(Option("equality", "none", "")), "A", "", stemZh = zh, meanings = meanings)

    @Test fun oldSavedQuestionsLoadWithoutChinese() {
        val old = """{"id":7,"version":1,"qtype":"form_cloze","stem":"x ____","options":[],"answer":"A","explanation_zh":""}"""
        val q = AppJson.decodeFromString<Question>(old)
        assertNull(q.stemZh); assertTrue(q.meanings.isEmpty())
    }

    @Test fun notesFillOnlyWhatIsMissing() {
        val items = listOf(pack(q(1), q(2, "已翻好", listOf("n. 平等")), q(3, "", listOf("n. 平等"))))
        assertEquals(listOf(1), items.needingNotes())   // "" means the Mac tried and gave up: do not ask again
        val merged = items.withNotes(listOf(Part5Note(1, "我們重視平等。", listOf("n. 平等")), Part5Note(2, null, emptyList())))
        val byId = merged.flatMap { it.questions }.associateBy { it.id }
        assertEquals("我們重視平等。", byId.getValue(1).stemZh)
        assertEquals("已翻好", byId.getValue(2).stemZh)        // a note without a translation keeps the old one
        assertEquals(listOf("n. 平等"), byId.getValue(2).meanings)
        assertTrue(merged.needingNotes().isEmpty())
    }

    @Test fun tappedTokensGiveTheWord() {
        assertEquals("costs", tappableWord("costs,"))
        assertEquals("company's", tappableWord("\"Company's"))
        assertNull(tappableWord("＿＿＿"))
        assertNull(tappableWord("a"))
    }
}
