package dev.learnlang.app

import dev.learnlang.app.data.ToeicTier
import dev.learnlang.app.data.ToeicWords
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ToeicWordsTest {
    private val tsl = listOf(
        "# comment",
        "18\tdeadline\tdeadlines",
        "38\tshipment\tshipments",
        "375\treimburse\treimburses,reimbursed,reimbursing",
        "941\treimbursement\treimbursements",
        "1\tmister\tmisters,mr",
        "1200\tmr\t",
    )

    @Test fun ranksBecomeTiers() {
        val w = ToeicWords.parse(tsl)
        assertEquals(ToeicTier.HOT, w.tier("deadline"))
        assertEquals(ToeicTier.HOT, w.tier("reimburse"))
        assertEquals(ToeicTier.COMMON, w.tier("reimbursement"))
        assertNull(w.tier("meeting"))
    }

    @Test fun formsAndCaseAreRecognised() {
        val w = ToeicWords.parse(tsl)
        assertEquals(ToeicTier.HOT, w.tier("Shipments"))
        assertEquals(ToeicTier.HOT, w.tier("reimbursed"))
        assertEquals(ToeicTier.COMMON, w.tier("reimbursements"))
    }

    @Test fun aHeadwordKeepsItsOwnRank() {
        // "mr" is a form of "mister" (rank 1) but also its own headword (rank 1200).
        assertEquals(ToeicTier.COMMON, ToeicWords.parse(tsl).tier("mr"))
    }

    @Test fun theBookWinsOverThePublicList() {
        val w = ToeicWords.parse(tsl, listOf("reimbursement 3", "deadline 1", "agenda 2  # from the book", ""))
        assertEquals(ToeicTier.HOT, w.tier("reimbursement"))
        assertEquals(ToeicTier.HOT, w.tier("reimbursements"))
        assertNull(w.tier("deadline"))
        assertNull(w.tier("deadlines"))
        assertEquals(ToeicTier.COMMON, w.tier("agenda"))
    }

    @Test fun theShippedListLoads() {
        val file = listOf("src/main/assets/toeic_tsl.txt", "app/src/main/assets/toeic_tsl.txt").map(::File).first { it.exists() }
        val w = ToeicWords.parse(file.readLines())
        assertTrue(w.size > 1250)
        assertEquals(ToeicTier.HOT, w.tier("invoice"))
        assertEquals(ToeicTier.HOT, w.tier("invoices"))
        assertEquals(ToeicTier.COMMON, w.tier("reimbursement"))
    }
}
