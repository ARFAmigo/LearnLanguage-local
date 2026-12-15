package dev.learnlang.app.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

// ── Server payloads (mirror server/src/learnlang/api.py) ─────────────────────

@Serializable
data class Option(
    val text: String,
    @SerialName("error_type") val errorType: String,
    @SerialName("reason_zh") val reasonZh: String,
)

@Serializable
data class Question(
    val id: Int,
    val version: Int,
    val qtype: String,
    val stem: String,
    val options: List<Option>,
    val answer: String,
    @SerialName("explanation_zh") val explanationZh: String,
    val evidence: String? = null,
    @SerialName("target_item_id") val targetItemId: Int? = null,
    val answered: String? = null, // filled by the server only when restoring after a reinstall
    @SerialName("stem_zh") val stemZh: String? = null, // 🤖 Part 5 translation; null = not yet, "" = none
    val meanings: List<String?> = emptyList(),          // 📖 dictionary meaning of each option (Part 5)
)

/** Chinese for a Part 5 question the phone already has (#11). */
@Serializable
data class Part5Note(
    val id: Int,
    @SerialName("stem_zh") val stemZh: String? = null,
    val meanings: List<String?> = emptyList(),
)

/** Question ids still waiting for a translation or option meanings. */
fun List<Pack>.needingNotes(): List<Int> =
    flatMap { it.questions }.filter { it.stemZh == null || it.meanings.isEmpty() }.map { it.id }

/** Puts fetched notes into the questions; a note without a translation keeps what the question had. */
fun List<Pack>.withNotes(notes: List<Part5Note>): List<Pack> {
    val byId = notes.associateBy { it.id }
    return map { p ->
        p.copy(questions = p.questions.map { q ->
            byId[q.id]?.let { n -> q.copy(stemZh = n.stemZh ?: q.stemZh, meanings = n.meanings.ifEmpty { q.meanings }) } ?: q
        })
    }
}

@Serializable
data class Pack(
    val id: Int,
    val slug: String,
    val profile: String,
    val genre: String,
    val scene: String? = null,
    val title: String? = null,
    val passage: String,
    val questions: List<Question>,
)

@Serializable
data class ReviewItem(
    val id: Int,
    @SerialName("word_id") val wordId: Int,
    val lemma: String,
    val kind: String,
    @SerialName("sense_idx") val senseIdx: Int? = null,
    @SerialName("edge_id") val edgeId: Int? = null,
    val cloze: String,
    val answer: String,
    @SerialName("context_sentence") val contextSentence: String? = null,
    @SerialName("due_at") val dueAt: String,
    @SerialName("interval_days") val intervalDays: Int,
    val reps: Int,
    val lapses: Int,
    val streak: Int,
    val familiar: Boolean,
    @SerialName("updated_at") val updatedAt: String,
)

@Serializable
data class Sense(val pos: String? = null, val meanings: List<String>)

@Serializable
data class Edge(
    val id: Int,
    val type: String,
    val target: String,
    @SerialName("target_pos") val targetPos: String = "",
    @SerialName("note_zh") val noteZh: String? = null,
    val example: String? = null,
    val source: String,
)

@Serializable
data class Word(
    val id: Int,
    val lang: String,
    val lemma: String,
    val pos: String? = null,
    val phonetic: String? = null,
    val senses: List<Sense> = emptyList(),
    @SerialName("def_source") val defSource: String,
    val enriched: Boolean = false,
    @SerialName("updated_at") val updatedAt: String,
    val edges: List<Edge> = emptyList(),
    val status: String = "learning",          // learning | known — set by the user
    val level: String? = null,                // estimated CEFR level
    val forms: Map<String, String> = emptyMap(), // 過去式 → decided ...
)

/** A dictionary result from the Mac (any ECDICT word, in the cards or not). */
@Serializable
data class DictEntry(
    val query: String,
    val found: Boolean,
    val lemma: String? = null,
    val phonetic: String? = null,
    val senses: List<Sense> = emptyList(),
    val forms: Map<String, String> = emptyMap(),
    val level: String? = null,
    @SerialName("word_id") val wordId: Int? = null,
    @SerialName("as_written") val asWritten: String? = null,
)

@Serializable
data class Suggestion(val word: String, val brief: String = "")

@Serializable
data class SuggestResponse(val words: List<Suggestion>)

@Serializable
data class WordStatusIn(
    @SerialName("word_id") val wordId: Int,
    val status: String,
    @SerialName("set_at") val setAt: String,
)

@Serializable
data class WordsResponse(@SerialName("server_time") val serverTime: String, val words: List<Word>)

@Serializable
data class AttemptIn(
    @SerialName("client_uuid") val clientUuid: String,
    val kind: String,
    @SerialName("question_id") val questionId: Int? = null,
    @SerialName("question_version") val questionVersion: Int? = null,
    @SerialName("review_item_id") val reviewItemId: Int? = null,
    val chosen: String? = null,
    @SerialName("self_grade") val selfGrade: String? = null,
    @SerialName("answered_at") val answeredAt: String,
)

@Serializable
data class LookupIn(
    @SerialName("client_uuid") val clientUuid: String,
    val lang: String = "en",
    @SerialName("raw_word") val rawWord: String,
    @SerialName("context_sentence") val contextSentence: String? = null,
    @SerialName("pack_id") val packId: Int? = null,
)

/** CEFR level; the newest change (phone or server) wins. */
@Serializable
data class LevelIO(
    val level: String,
    val source: String, // "placement" | "manual"
    @SerialName("set_at") val setAt: String,
)

@Serializable
data class PlacementItem(
    val level: String,
    val word: String,
    val phonetic: String? = null,
    val options: List<String>,
    val answer: Int,
)

@Serializable
data class PlacementTest(
    val items: List<PlacementItem>,
    @SerialName("per_level") val perLevel: Int = 4,
    @SerialName("pass_min") val passMin: Int = 3,
)

@Serializable
data class StockCount(
    val key: String = "",
    val label: String = "",
    val total: Int = 0,
    val unanswered: Int = 0,
    val answered: Int = 0,
    val correct: Int = 0,
)

@Serializable
data class RunStat(
    @SerialName("started_at") val startedAt: String,
    val produced: Int = 0,
    val rejected: Int = 0,
    val relations: Int = 0,
    val minutes: Double = 0.0,
    val part5: Int = 0,
)

/** Standalone Part 5 questions on the Mac (separate cap from reading packs). */
@Serializable
data class Part5Stock(
    val cap: Int = 300,
    val total: Int = 0,
    val unanswered: Int = 0,
    val answered: Int = 0,
    val correct: Int = 0,
    @SerialName("by_kind") val byKind: List<StockCount> = emptyList(),
)

/** Question stock on the Mac (all packs, not only the ones on this phone). */
@Serializable
data class StockStats(
    val cap: Int = 1000,           // 0 = no cap; counts unanswered questions
    val total: Int = 0,
    val unanswered: Int = 0,
    val answered: Int = 0,
    val correct: Int = 0,
    @SerialName("by_type") val byType: List<StockCount> = emptyList(),
    @SerialName("by_level") val byLevel: List<StockCount> = emptyList(),
    @SerialName("recent_runs") val recentRuns: List<RunStat> = emptyList(),
    val part5: Part5Stock? = null,
)

@Serializable
data class StockCapIn(val cap: Int, @SerialName("set_at") val setAt: String)

@Serializable
data class SyncRequest(
    val writing: List<WritingLog> = emptyList(),
    val reports: Map<Int, String> = emptyMap(),
    @SerialName("stock_cap") val stockCap: StockCapIn? = null,
    @SerialName("part5_cap") val part5Cap: StockCapIn? = null,
    val level: LevelIO? = null,
    @SerialName("word_status") val wordStatus: List<WordStatusIn> = emptyList(),
    val attempts: List<AttemptIn> = emptyList(),
    val lookups: List<LookupIn> = emptyList(),
    @SerialName("acked_pack_ids") val ackedPackIds: List<Int> = emptyList(),
    val since: String? = null,
)

@Serializable
data class Rejected(@SerialName("client_uuid") val clientUuid: String, val reason: String)

@Serializable
data class LookupResult(
    @SerialName("client_uuid") val clientUuid: String,
    val status: String,
    @SerialName("word_id") val wordId: Int? = null,
)

@Serializable
data class BatchRun(
    @SerialName("started_at") val startedAt: String,
    @SerialName("finished_at") val finishedAt: String? = null,
    val produced: Int,
    val rejected: Int,
    val relations: Int = 0,
)

@Serializable
data class BatchStatus(
    @SerialName("pending_jobs") val pendingJobs: Int = 0,
    @SerialName("last_run") val lastRun: BatchRun? = null,
)

@Serializable
data class SyncResponse(
    val writingAck: List<String> = emptyList(),
    val exercises: List<PracticeSet> = emptyList(),
    val quality: Map<String, Int> = emptyMap(),
    @SerialName("blocked_reviews") val blockedReviews: Set<Int> = emptySet(),
    val blocked: Set<Int> = emptySet(),
    @SerialName("server_time") val serverTime: String,
    @SerialName("accepted_attempts") val acceptedAttempts: List<String>,
    @SerialName("duplicate_attempts") val duplicateAttempts: List<String>,
    @SerialName("rejected_attempts") val rejectedAttempts: List<Rejected>,
    val lookups: List<LookupResult>,
    @SerialName("acked_pack_ids") val ackedPackIds: List<Int>,
    @SerialName("review_items") val reviewItems: List<ReviewItem>,
    val batch: BatchStatus? = null,
    val level: LevelIO? = null,
    val stock: StockStats? = null,
)

// ── Local state, saved as one JSON file on the phone ──────────────────────────

@Serializable
data class LookupEntry(
    val clientUuid: String,
    val rawWord: String,
    val contextSentence: String? = null,
    val status: String = "queued", // queued (not yet synced) / done / pending (waiting for nightly batch)
    val wordId: Int? = null,
    val createdAt: String,
)

@Serializable
data class AppState(
    val coach: Coach = Coach(),
    val serverUrl: String = "",
    val serverUrlCustom: Boolean = false, // false: follow the build's default URL
    val token: String = "",
    val packs: List<Pack> = emptyList(),
    val reviewItems: List<ReviewItem> = emptyList(),
    val words: List<Word> = emptyList(),
    val lookups: List<LookupEntry> = emptyList(),
    val pendingAttempts: List<AttemptIn> = emptyList(),
    val pendingLookups: List<LookupIn> = emptyList(),
    val pendingAcks: List<Int> = emptyList(),
    val answers: Map<Int, String> = emptyMap(),       // questionId -> chosen letter
    val reviewedOn: Map<Int, String> = emptyMap(),    // reviewItemId -> local date answered
    val reviewSince: String? = null,
    val wordsSince: String? = null,
    val lastSyncAt: String? = null,
    val syncIntervalHours: Int = 3, // background sync; 0 = off
    val batch: BatchStatus? = null,  // question generation status on the Mac
    val level: LevelIO? = null,
    val levelDirty: Boolean = false,  // changed on the phone, not uploaded yet
    val pendingWordStatus: List<WordStatusIn> = emptyList(),
    val stock: StockStats? = null,
    val pendingStockCap: StockCapIn? = null,
    // Part 5: standalone questions, answered in sets of part5Size and graded together ("交卷")
    val part5Items: List<Pack> = emptyList(),
    val part5Size: Int = 5,
    val part5Session: Part5Session? = null,
    val pendingPart5Cap: StockCapIn? = null,
    val zh: Map<String, String> = emptyMap(),  // Chinese for Part 6/7 answer pages (#25), see ReadingZh.kt
)

/** One Part 5 set in progress; survives leaving the app until it is handed in. */
@Serializable
data class Part5Session(
    val questionIds: List<Int>,
    val unsure: Set<Int> = emptySet(),
    val draft: Map<Int, String> = emptyMap(), // questionId -> letter, changeable until submitted
    val current: Int = 0,
    val elapsedSec: Int = 0,                  // time spent on this screen only (not while the app is closed)
    val startedAt: String,
    val submittedAt: String? = null,
)
