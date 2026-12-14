package dev.learnlang.app

import dev.learnlang.app.data.*
import org.junit.Assert.*
import org.junit.Test

/** Fixes from the 8316bdd review: daily credit, contractions, retry after "check", English items. */
class ReviewFixesTest {
    private val day = "2026-12-14"

    @Test fun lookingAtTheAnswerDoesNotCountAndSameSentenceCountsOnce() {
        val logs = listOf(
            WritingLog("past-0", day, "show", "review", 5, 10),
            WritingLog("past-0", day, "show", "review", 5, 10),
            WritingLog("habit-0", day, "ok", "solo", 0, 30),
            WritingLog("habit-0", day, "ok", "solo", 0, 20),
            WritingLog("plan-0", day, "check", "check", 0, 40),
        )
        assertEquals(2, Coach(writing = logs).creditedSentences()[day])
        assertNull(Coach(writing = logs.take(2)).creditedSentences()[day])
    }

    @Test fun contractedAuxiliaryErrorIsCaught() {
        val q = writingBank.first { it.id.startsWith("negative-") && it.rightPart == "receive" }
        assertEquals("error", q.grade("I didn't received a reply yesterday."))
        assertEquals("ok", q.grade("I didn't receive a reply yesterday."))
        assertEquals("ok", q.grade("Yesterday, I didn't receive a reply."))
        val future = writingBank.first { it.id.startsWith("future-") && it.rightPart == "discuss" }
        assertEquals("error", future.grade("We'll discussed the budget tomorrow."))
        assertEquals("ok", future.grade("We'll discuss the budget tomorrow."))
    }

    @Test fun becauseWithoutOfIsCaughtInTheParaphrase() {
        val q = writingBank.first { it.zh.startsWith("因為天氣不好") }
        assertEquals("error", q.grade("We decided to put off the meeting because bad weather."))
        assertEquals("ok", q.grade("We decided to put off the meeting because of bad weather."))
    }

    @Test fun rewriteAfterUnlistedAnswerIsNotACorrection() {
        val q = writingBank.first { it.zh == "我昨天寄出了發票。" }
        val first = requireNotNull(q.evaluate(WritingDraft(q.id, text = "Yesterday I sent out the invoice.")))
        assertEquals("check", first.feedback)
        val retry = requireNotNull(q.evaluate(first.copy(feedback = "", text = "I sent the invoice yesterday.")))
        assertEquals("alt", retry.outcome())
        assertEquals("Yesterday I sent out the invoice.", retry.firstText)
        assertEquals(0, retry.help)
        // a real error followed by the listed sentence is still a correction
        val wrong = requireNotNull(q.evaluate(WritingDraft(q.id, text = "I send the invoice yesterday.")))
        assertEquals("fixed", requireNotNull(q.evaluate(wrong.copy(feedback = "", text = "I sent the invoice yesterday."))).outcome())
    }

    @Test fun pleaseBeforeTheVerbIsAccepted() {
        val q = writingBank.first { it.zh == "可以請你寄給我收據嗎？" }
        assertEquals("ok", q.grade("Could you please send the receipt to me?"))
        assertEquals("ok", q.grade("Could you send the receipt to me, please?"))
    }

    @Test fun normalizationKeepsListedAnswersDistinctFromTheirMistakes() {
        for (q in writingBank) {
            q.answers.forEach { assertEquals("${q.id}: $it", "ok", q.grade(it)) }
            assertEquals("${q.id}: ${q.mistake}", "error", q.grade(q.mistake))
        }
    }
}
