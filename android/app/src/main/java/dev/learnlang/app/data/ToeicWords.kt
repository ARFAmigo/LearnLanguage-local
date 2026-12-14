package dev.learnlang.app.data

/**
 * How often a word shows up on the TOEIC.
 * HOT = 🔥 常出現, COMMON = ⭐ 會出現. Words not on any list get no mark: most are everyday
 * words (meeting, price) that the TOEIC list leaves out on purpose, the rest are rare.
 */
enum class ToeicTier(val mark: String, val label: String) {
    HOT("🔥", "多益常出現"),
    COMMON("⭐", "多益會出現"),
}

/**
 * The TOEIC word marks, built from the public TOEIC Service List (assets/toeic_tsl.txt) and,
 * when present, the Owner's private list from their own book (assets/toeic_book.txt, not in
 * the repo). The book's level wins over the public list.
 */
class ToeicWords(private val tiers: Map<String, ToeicTier>) {
    fun tier(word: String): ToeicTier? = tiers[word.lowercase().trim('\'', '-', '.', ',')]

    val size: Int get() = tiers.size

    companion object {
        /** TSL ranks 1..HOT_RANK are 🔥, the rest of the list ⭐. */
        const val HOT_RANK = 400

        val EMPTY = ToeicWords(emptyMap())

        /**
         * [tsl]: lines "rank<TAB>word<TAB>form,form"; '#' lines are comments.
         * [book]: lines "word level" with level 3 (🔥), 2 (⭐) or 1/0 (no mark), '#' comments allowed.
         */
        fun parse(tsl: List<String>, book: List<String> = emptyList()): ToeicWords {
            val tiers = HashMap<String, ToeicTier>()
            val headwords = HashSet<String>()
            for (line in tsl) {
                if (line.isBlank() || line.startsWith("#")) continue
                val parts = line.split('\t')
                val rank = parts.getOrNull(0)?.trim()?.toIntOrNull() ?: continue
                val word = parts.getOrNull(1)?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: continue
                val tier = if (rank <= HOT_RANK) ToeicTier.HOT else ToeicTier.COMMON
                // A headword keeps its own rank even if it is also a form of another word.
                tiers[word] = tier
                headwords += word
                parts.getOrNull(2)?.split(',')?.map { it.trim().lowercase() }?.filter { it.isNotEmpty() }?.forEach { form ->
                    if (form in headwords) return@forEach
                    val old = tiers[form]
                    if (old == null || tier.ordinal < old.ordinal) tiers[form] = tier
                }
            }
            val bookTiers = HashMap<String, ToeicTier?>()
            for (line in book) {
                val text = line.substringBefore('#').trim()
                if (text.isEmpty()) continue
                val parts = text.split(Regex("[\\s,\\t]+"))
                val word = parts[0].lowercase()
                val level = parts.getOrNull(1)?.toIntOrNull() ?: 2
                bookTiers[word] = when { level >= 3 -> ToeicTier.HOT; level == 2 -> ToeicTier.COMMON; else -> null }
            }
            // The book overrides the word and the forms that point to it.
            if (bookTiers.isNotEmpty()) {
                val formsOf = HashMap<String, MutableList<String>>()
                for (line in tsl) {
                    if (line.isBlank() || line.startsWith("#")) continue
                    val parts = line.split('\t')
                    val word = parts.getOrNull(1)?.trim()?.lowercase() ?: continue
                    formsOf[word] = parts.getOrNull(2)?.split(',')?.map { it.trim().lowercase() }
                        ?.filter { it.isNotEmpty() && it !in headwords }?.toMutableList() ?: mutableListOf()
                }
                for ((word, tier) in bookTiers) {
                    for (w in listOf(word) + formsOf[word].orEmpty()) {
                        if (tier == null) tiers.remove(w) else tiers[w] = tier
                    }
                }
            }
            return ToeicWords(tiers)
        }
    }
}
