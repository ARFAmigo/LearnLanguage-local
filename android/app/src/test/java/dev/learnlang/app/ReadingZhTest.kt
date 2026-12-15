package dev.learnlang.app

import dev.learnlang.app.data.*
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class ReadingZhTest {
    private val part6 = PracticeSet(1, 6, "搬遷", "We are moving. [1] the office will close.\n\nPlease pack [2] desk.",
        listOf(SetQuestion("[1]", listOf("However", "Because", "Unless", "Although"), 'A', "轉折"),
               SetQuestion("[2]", listOf("your", "you", "yours", "yourself"), 'A', "所有格")))
    private val part7 = PracticeSet(2, 7, "會員信", "Thank you for joining   our club.",
        listOf(SetQuestion("Why was the letter sent?", listOf("To welcome a member", "To ask for payment",
            "To cancel a booking", "To announce a sale"), 'A', "第一句")))

    @Test fun gradedLinesFillPart6BlanksAndDropMarkersForTranslation() {
        val lines = part6.gradedLines()
        assertEquals("We are moving. [1] However the office will close.", lines[0])
        assertEquals("We are moving. However the office will close.", lineForZh(lines[0]))
        assertTrue(lines[1].isBlank())
    }

    @Test fun textsCoverLinesQuestionsAndOptionsButNotListening() {
        assertTrue("We are moving. However the office will close." in part6.zhTexts())
        assertTrue("your" in part6.zhTexts())
        assertFalse(part6.zhTexts().any { it.isBlank() })
        assertTrue("Why was the letter sent?" in part7.zhTexts())
        assertEquals(emptyList<String>(), part7.copy(part = 3).zhTexts())
    }

    @Test fun neededSkipsKnownAndNormalizesSpaces() {
        val state = AppState(zh = mapOf("Thank you for joining our club." to "🤖 謝謝你加入我們的俱樂部。"))
        val needed = neededZh(state, listOf(part7))
        assertFalse("Thank you for joining our club." in needed.texts)
        assertEquals(listOf("Why was the letter sent?"), needed.texts)        // lines and questions: translated
        assertTrue("To welcome a member" in needed.words)                      // options: may get 📖
        assertEquals(3, neededZh(state, listOf(part7), limit = 3).let { it.texts.size + it.words.size })
    }

    @Test fun queuedNotesAreAskedAgainAndFailuresAreKeptEmpty() {
        val zh = emptyMap<String, String>().withZh(listOf(
            ZhNote("To  welcome a member", "歡迎新會員", "🤖"),
            ZhNote("Why was the letter sent?", null, "🤖"),
            ZhNote("xqzv", "", "📖")))
        assertEquals("🤖 歡迎新會員", zh.zhFor("To welcome a member"))
        assertNull(zh.zhFor("Why was the letter sent?"))     // still on the Mac's list
        assertEquals("", zh.zhFor("xqzv"))                  // none can be made: not asked again
        assertFalse("xqzv" in neededZh(AppState(zh = zh), listOf(part7.copy(
            questions = listOf(SetQuestion("Q?", listOf("xqzv", "b c", "d e", "f g"), 'A', ""))))).words)
    }

    @Test fun packParagraphsCarryTheClozeAnswer() {
        val opts = listOf("However", "Because", "Unless", "So").map { Option(it, "none", "") }
        val pack = Pack(1, "p", "en-toeic", "email", passage = "Hello team.\n\n[[B1]], the meeting moved.",
            questions = listOf(Question(5, 1, "context_cloze", "", opts, "A", "")))
        assertEquals(listOf("Hello team.", "However, the meeting moved."), pack.filledParagraphs())
    }

    @Test fun oldSaveWithoutZhLoads() {
        val s = Json { ignoreUnknownKeys = true }.decodeFromString<AppState>("""{"packs":[]}""")
        assertEquals(emptyMap<String, String>(), s.zh)
    }
}
