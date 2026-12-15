package dev.learnlang.app.data

import kotlinx.serialization.Serializable

// Chinese for Part 6/7 answer pages (#25). The phone asks the Mac for the texts it shows after grading:
// 📖 dictionary meanings for short options at once, 🤖 translations made by the nightly batch.
// AppState.zh keeps the answers by normalized English text: "🤖 中文" / "📖 n. 意思", "" = none can be made.

/** texts: passage lines and questions (always translated); words: answer options (📖 when up to three words). */
@Serializable
data class ZhIn(val texts: List<String> = emptyList(), val words: List<String> = emptyList())

@Serializable
data class ZhNote(val text: String, val zh: String? = null, val src: String = "")

private val SPACES = Regex("\\s+")
private val MARK = Regex("\\[\\d+\\]\\s*")
const val PACK_BLANK = "[[B1]]"

/** Same normalization as the Mac (reading_zh.norm): trimmed, single spaces. */
fun zhKey(text: String): String = text.trim().split(SPACES).filter { it.isNotEmpty() }.joinToString(" ")

/** Passage lines as shown after grading; Part 6 blanks carry the right answer ("[1] However"). */
fun PracticeSet.gradedLines(): List<String> {
    var body = passage
    if (part == 6) questions.forEach { q -> body = body.replace(q.text, "${q.text} ${q.choices[q.key - 'A']}") }
    return body.lines()
}

/** The English to translate for a passage line: without the "[1]" markers. */
fun lineForZh(line: String): String = MARK.replace(line, "")

fun PracticeSet.zhLines(): List<String> =
    if (part !in 6..7) emptyList()
    else gradedLines().filter { it.isNotBlank() }.map(::lineForZh) + (if (part == 7) questions.map { it.text } else emptyList())

fun PracticeSet.zhOptions(): List<String> = if (part !in 6..7) emptyList() else questions.flatMap { it.choices }

fun PracticeSet.zhTexts(): List<String> = zhLines() + zhOptions()

/** Paragraphs of a reading pack with the blank filled by the right answer. */
fun Pack.filledParagraphs(): List<String> {
    val cloze = questions.firstOrNull { it.qtype == "context_cloze" }
    val fill = cloze?.let { it.options[it.answer[0] - 'A'].text } ?: "＿＿＿"
    return passage.replace(PACK_BLANK, fill).lines().filter { it.isNotBlank() }
}

fun Pack.zhLines(): List<String> = filledParagraphs() + questions.filter { it.qtype == "comprehension" }.map { it.stem }

fun Pack.zhOptions(): List<String> = questions.flatMap { q -> q.options.map { it.text } }

fun Pack.zhTexts(): List<String> = zhLines() + zhOptions()

/** What on Part 6/7 pages has no Chinese on the phone yet, at most `limit` in all. */
fun neededZh(state: AppState, builtIn: List<PracticeSet>, limit: Int = 500): ZhIn {
    val sets = builtIn + state.coach.exercises
    fun fresh(xs: List<String>) = xs.map(::zhKey).filter { it.isNotEmpty() && it !in state.zh }.distinct()
    val texts = fresh(sets.flatMap { it.zhLines() } + state.packs.flatMap { it.zhLines() }).take(limit)
    val words = fresh(sets.flatMap { it.zhOptions() } + state.packs.flatMap { it.zhOptions() })
        .filter { it !in texts }.take(limit - texts.size)
    return ZhIn(texts, words)
}

/** Keeps the answered notes; one still queued on the Mac (zh null) is asked for again next sync. */
fun Map<String, String>.withZh(notes: List<ZhNote>): Map<String, String> =
    this + notes.filter { it.zh != null }.associate { n ->
        zhKey(n.text) to (if (n.zh!!.isBlank()) "" else "${n.src} ${n.zh}".trim())
    }

/** The note for a text: "" when none can be made, null while the Mac has not made it yet. */
fun Map<String, String>.zhFor(text: String): String? = this[zhKey(text)]
