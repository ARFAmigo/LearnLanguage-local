package dev.learnlang.app.ui

import android.os.SystemClock
import dev.learnlang.app.data.MockExam

enum class MockPhase { Listening, Reading, Done }

/**
 * A running mock test. listenAt is the group whose audio is playing; frontier is the furthest reading group
 * reached. viewing is a group the user went back to (null: the current one).
 */
data class MockSession(
    val exam: MockExam,
    val picks: Map<Int, Char> = emptyMap(),
    val phase: MockPhase = if (exam.listening.isEmpty()) MockPhase.Reading else MockPhase.Listening,
    val listenAt: Int = 0,
    val frontier: Int = 0,
    val viewing: Int? = null,
    val readingEndsAt: Long = if (exam.listening.isEmpty()) SystemClock.elapsedRealtime() + exam.readingSeconds * 1000L else 0,
    val readingUsedSec: Int = 0,
) {
    val groups get() = if (phase == MockPhase.Listening) exam.listening else exam.reading
    val current get() = if (phase == MockPhase.Listening) listenAt else frontier
    val shown get() = viewing ?: current

    fun pick(no: Int, letter: Char) = copy(picks = picks + (no to letter))

    /** Listening audio for the current group has finished and its answer time is over. */
    fun nextListening(): MockSession {
        if (phase != MockPhase.Listening) return this
        if (listenAt + 1 < exam.listening.size) return copy(listenAt = listenAt + 1, viewing = viewing?.takeIf { it <= listenAt })
        if (exam.reading.isEmpty()) return this   // listening-only: the screen hands it in
        return copy(phase = MockPhase.Reading, viewing = null, frontier = 0,
                    readingEndsAt = SystemClock.elapsedRealtime() + exam.readingSeconds * 1000L)
    }

    fun nextReading() = if (frontier + 1 < exam.reading.size) copy(frontier = frontier + 1, viewing = null) else copy(viewing = null)

    fun readingLeft() = ((readingEndsAt - SystemClock.elapsedRealtime()) / 1000).toInt().coerceAtLeast(0)

    fun readingUsed() = if (exam.reading.isEmpty() || readingEndsAt == 0L) 0
        else (exam.readingSeconds - readingLeft()).coerceIn(0, exam.readingSeconds)
}
