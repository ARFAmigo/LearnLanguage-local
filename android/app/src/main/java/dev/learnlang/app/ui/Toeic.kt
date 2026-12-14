package dev.learnlang.app.ui

import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import dev.learnlang.app.data.ToeicWords

/** The TOEIC word marks, loaded once at the app root. */
val LocalToeic = staticCompositionLocalOf { ToeicWords.EMPTY }

@Composable
fun rememberToeicWords(): ToeicWords {
    val context = LocalContext.current
    return remember { loadToeicWords(context) }
}

private fun loadToeicWords(context: Context): ToeicWords {
    fun read(name: String): List<String> =
        runCatching { context.assets.open(name).bufferedReader().use { it.readLines() } }.getOrDefault(emptyList())
    return ToeicWords.parse(read("toeic_tsl.txt"), read("toeic_book.txt"))
}

/** "🔥 多益常出現" next to a word, or nothing. */
@Composable
fun ToeicBadge(word: String) {
    val tier = LocalToeic.current.tier(word) ?: return
    Text("${tier.mark} ${tier.label}", style = MaterialTheme.typography.labelMedium,
         color = MaterialTheme.colorScheme.tertiary)
}

const val TOEIC_LEGEND = "🔥 多益常出現　⭐ 多益會出現"
