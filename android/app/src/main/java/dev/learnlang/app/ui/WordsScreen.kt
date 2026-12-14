package dev.learnlang.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.learnlang.app.data.AppState
import dev.learnlang.app.data.DictEntry
import dev.learnlang.app.data.Sense
import dev.learnlang.app.data.Suggestion
import dev.learnlang.app.data.Word
import kotlinx.coroutines.delay

private val EDGE_TYPES = listOf(
    "family" to "詞族（同一個字根）",
    "collocation" to "搭配（常一起出現）",
    "nuance" to "語氣差異（意思接近）",
    "contrast" to "對比（容易混淆／相反）",
)
private fun sourceBadge(source: String) = when (source) {
    "dict" -> "📖"
    "manual" -> "✍️"
    else -> "🤖"
}

/** Actions the word pages need from the ViewModel. */
class WordActions(
    val speak: (String) -> Unit,
    val setStatus: (Int, String) -> Unit,
    val addWord: (String) -> Unit,
    val lookup: suspend (String) -> DictEntry?,
    val suggest: suspend (String) -> List<Suggestion>,
)

private enum class Filter(val label: String) { Learning("學習中"), Known("我會了"), All("全部") }

@Composable
fun WordsScreen(state: AppState, modifier: Modifier, actions: WordActions) {
    // a stack of opened words: tapping a related word pushes it, back pops it
    val stack = remember { mutableStateListOf<String>() }
    BackHandler(enabled = stack.isNotEmpty()) { stack.removeAt(stack.lastIndex) }

    if (stack.isNotEmpty()) {
        WordDetail(stack.last(), state, modifier, actions,
                   onOpen = { stack.add(it) }, onBack = { stack.removeAt(stack.lastIndex) })
    } else {
        WordList(state, modifier, actions, onOpen = { stack.add(it) })
    }
}

// ── list ────────────────────────────────────────────────────────────────────

@Composable
private fun WordList(state: AppState, modifier: Modifier, actions: WordActions, onOpen: (String) -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf(Filter.Learning) }
    var suggestions by remember { mutableStateOf<List<Suggestion>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }

    LaunchedEffect(query) {
        suggestions = emptyList()
        if (query.isBlank()) return@LaunchedEffect
        searching = true
        delay(300)  // wait until typing pauses
        suggestions = actions.suggest(query)
        searching = false
    }

    val q = query.trim()
    val mine = state.words.filter { q.isNotEmpty() && it.lemma.contains(q, ignoreCase = true) }
    val counts = mapOf(
        Filter.Learning to state.words.count { it.status != "known" },
        Filter.Known to state.words.count { it.status == "known" },
        Filter.All to state.words.size,
    )
    val listed = when (filter) {
        Filter.Learning -> state.words.filter { it.status != "known" }
        Filter.Known -> state.words.filter { it.status == "known" }
        Filter.All -> state.words
    }
    val notFound = state.lookups.filter { it.status == "pending" }

    LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Text("詞卡", style = MaterialTheme.typography.headlineSmall)
            Text("學習中 ${counts[Filter.Learning]}　·　已掌握 ${counts[Filter.Known]}",
                style = MaterialTheme.typography.bodyMedium, color = Ink.Review.color)
        }
        item {
            OutlinedTextField(query, { query = it }, label = { Text("查字典（輸入英文單字）") }, singleLine = true,
                              modifier = Modifier.fillMaxWidth())
        }

        if (q.isNotEmpty()) {
            if (mine.isNotEmpty()) {
                item { Text("我的詞卡", style = MaterialTheme.typography.titleSmall) }
                items(mine, key = { "m-" + it.id }) { w -> WordRow(w, actions, onOpen) }
            }
            item { Text("字典", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp)) }
            if (searching) item { CircularProgressIndicator(Modifier.padding(8.dp), strokeWidth = 2.dp) }
            else if (suggestions.isEmpty()) item {
                Text("找不到，或連不到 Mac（字典查詢需要連線，詞卡裡的字離線也能看）。",
                     style = MaterialTheme.typography.bodySmall)
            }
            items(suggestions, key = { "s-" + it.word }) { s ->
                Card(Modifier.fillMaxWidth().clickable { onOpen(s.word) }) {
                    Column(Modifier.padding(12.dp)) {
                        Text(s.word, style = MaterialTheme.typography.titleMedium)
                        Text(s.brief, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            return@LazyColumn
        }

        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Filter.entries.forEach { f ->
                    FilterChip(selected = filter == f, onClick = { filter = f },
                               label = { Text("${f.label} ${counts[f]}") })
                }
            }
        }
        if (listed.isEmpty()) item {
            Text(when (filter) {
                Filter.Known -> "還沒有標記「我會了」的字。點開單字就能標記。"
                else -> "還沒有詞卡。讀短文時長按不懂的字，或在上面查字典加入。"
            }, style = MaterialTheme.typography.bodyMedium)
        }
        items(listed, key = { it.id }) { w -> WordRow(w, actions, onOpen) }

        if (notFound.isNotEmpty()) {
            item { HorizontalDivider(Modifier.padding(vertical = 8.dp)) }
            item {
                Text("字典裡找不到的字", style = MaterialTheme.typography.titleSmall)
                Text("可能是專有名詞或拼法不同，之後由夜間 AI 處理。", style = MaterialTheme.typography.bodySmall)
            }
            items(notFound, key = { "lk-" + it.clientUuid }) { lk ->
                Text("・${lk.rawWord}" + (lk.contextSentence?.let { "　「$it」" } ?: ""),
                     style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun WordRow(w: Word, actions: WordActions, onOpen: (String) -> Unit) {
    Card(Modifier.fillMaxWidth().clickable { onOpen(w.lemma) }) {
        Row(Modifier.padding(start = 12.dp, top = 8.dp, bottom = 8.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(w.lemma, style = MaterialTheme.typography.titleMedium)
                    w.level?.let { LevelBadge(it) }
                    LocalToeic.current.tier(w.lemma)?.let { Text(it.mark) }
                    if (w.status == "known") Text("✓ 我會了", style = MaterialTheme.typography.labelSmall,
                                                  color = MaterialTheme.colorScheme.primary)
                }
                w.senses.firstOrNull()?.let {
                    Text("${it.pos ?: ""} ${it.meanings.take(3).joinToString("；")}",
                         style = MaterialTheme.typography.bodyMedium, maxLines = 1)
                }
            }
            SpeakButton { actions.speak(w.lemma) }
        }
    }
}

@Composable
private fun SpeakButton(onClick: () -> Unit) {
    IconButton(onClick = onClick) { Text("🔊", fontSize = 20.sp) }
}

@Composable
private fun LevelBadge(level: String) {
    Text(level, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
}

// ── detail ──────────────────────────────────────────────────────────────────

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WordDetail(lemma: String, state: AppState, modifier: Modifier, actions: WordActions,
                       onOpen: (String) -> Unit, onBack: () -> Unit) {
    val card = state.words.firstOrNull { it.lemma.equals(lemma, ignoreCase = true) }
    var entry by remember(lemma) { mutableStateOf<DictEntry?>(null) }
    var loading by remember(lemma) { mutableStateOf(false) }
    LaunchedEffect(lemma, card == null) {
        if (card == null) {
            loading = true
            entry = actions.lookup(lemma)
            loading = false
        }
    }
    // The word as shown: from the cards (offline) or from the dictionary on the Mac.
    val word = card?.lemma ?: entry?.lemma ?: lemma
    val phonetic = card?.phonetic ?: entry?.phonetic
    val senses: List<Sense> = card?.senses ?: entry?.senses ?: emptyList()
    val forms = card?.forms ?: entry?.forms ?: emptyMap()
    val level = card?.level ?: entry?.level

    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
           verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") }
            Text(word, fontSize = 30.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            SpeakButton { actions.speak(word) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            phonetic?.takeIf { it.isNotBlank() }?.let { Text("/$it/", style = MaterialTheme.typography.bodyLarge) }
            level?.let { Text("難度 $it", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary) }
            ToeicBadge(word)
        }

        when {
            card != null -> StatusCard(card, state, actions)
            loading -> CircularProgressIndicator(strokeWidth = 2.dp)
            entry == null -> Text("連不到 Mac，查不到字典。", style = MaterialTheme.typography.bodyMedium)
            entry?.found == false -> Text("字典裡沒有「$lemma」。", style = MaterialTheme.typography.bodyMedium)
            else -> Button(onClick = { actions.addWord(word) }) { Text("加入詞卡") }
        }
        entry?.asWritten?.let { Text("「${entry?.query}」本身：$it", style = MaterialTheme.typography.bodySmall) }

        if (senses.isNotEmpty()) {
            Section("字典釋義 📖")
            senses.forEach { s -> Text("${s.pos ?: ""} ${s.meanings.joinToString("；")}") }
        }

        if (forms.isNotEmpty()) {
            Section("變化形（點一下聽發音）")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                forms.forEach { (label, value) ->
                    value.split(",").map { it.trim() }.filter { it.isNotEmpty() }.forEach { v ->
                        AssistChip(onClick = { actions.speak(v) }, label = { Text("$label $v") })
                    }
                }
            }
        }

        WordNetwork(word, card, state, actions, onOpen)

        card?.let { w ->
            val contexts = (state.lookups.filter { it.wordId == w.id }.mapNotNull { it.contextSentence } +
                state.reviewItems.filter { it.wordId == w.id }.mapNotNull { it.contextSentence }).distinct()
            if (contexts.isNotEmpty()) {
                Section("你在短文裡遇到它的句子")
                contexts.forEach { Text("「$it」", style = MaterialTheme.typography.bodyMedium) }
            }
        }
        Text("📖 字典　✍️ 人工校對　🤖 AI 產生（僅供參考）", style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun Section(title: String) {
    Text(title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 4.dp))
}

@Composable
private fun StatusCard(w: Word, state: AppState, actions: WordActions) {
    val items = state.reviewItems.filter { it.wordId == w.id }
    val known = w.status == "known"
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(
        containerColor = if (known) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                when {
                    known -> "✓ 你標記為「我會了」：不會再出現在複習裡。"
                    items.isEmpty() -> "學習中：答過包含這個字的題目後，會排進複習。"
                    else -> "學習中：下次複習 ${items.minOf { it.dueAt }}，連續答對 ${items.maxOf { it.streak }} 次。"
                },
                style = MaterialTheme.typography.bodyMedium,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (known) {
                    OutlinedButton(onClick = { actions.setStatus(w.id, "learning") }) { Text("其實還不會") }
                } else {
                    Button(onClick = { actions.setStatus(w.id, "known") }) { Text("我會了") }
                    OutlinedButton(onClick = { actions.setStatus(w.id, "learning") }) { Text("還不會，今天複習") }
                }
            }
        }
    }
}

/**
 * The word web around one word: its own relations plus the cards that point to it.
 * Tapping a related single word opens it (pushes onto the stack); a phrase is spoken instead.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WordNetwork(word: String, card: Word?, state: AppState, actions: WordActions, onOpen: (String) -> Unit) {
    val own = card?.edges ?: emptyList()
    val incoming = state.words.filter { w -> w.lemma != word && w.edges.any { e -> e.target.split(" ").any { it.equals(word, true) } } }

    Section("單字網路")
    Text("一個字連到下一個字：點相關的字就會跳過去，按返回回到上一個字。",
         style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    if (own.isEmpty() && incoming.isEmpty()) {
        Text("還沒有相關的字。答題時考到的搭配、詞族會自動連上；之後夜間 AI 也會幫忙補（🤖）。",
             style = MaterialTheme.typography.bodyMedium)
        return
    }
    EDGE_TYPES.forEach { (type, label) ->
        val edges = own.filter { it.type == type }
        if (edges.isEmpty()) return@forEach
        Text(label, style = MaterialTheme.typography.labelLarge)
        edges.forEach { e ->
            val single = !e.target.contains(" ")
            Column {
                AssistChip(
                    onClick = { if (single) onOpen(e.target) else actions.speak(e.target) },
                    label = { Text("${sourceBadge(e.source)} ${e.target}" + if (single) "  →" else "  🔊") },
                )
                e.noteZh?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                e.example?.let { Text(it, style = MaterialTheme.typography.bodySmall,
                                      color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        }
    }
    if (incoming.isNotEmpty()) {
        Text("連到這個字的詞卡", style = MaterialTheme.typography.labelLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            incoming.forEach { w -> AssistChip(onClick = { onOpen(w.lemma) }, label = { Text("${w.lemma}  →") }) }
        }
    }
}


/** The word card and its web opened from elsewhere (Part 5 answers, #11), with its own back stack. */
@Composable
fun WordBrowser(start: String, state: AppState, actions: WordActions, onClose: () -> Unit) {
    val stack = remember(start) { mutableStateListOf(start) }
    androidx.compose.ui.window.Dialog(onDismissRequest = onClose,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false,
                                                                 dismissOnBackPress = false)) {
        BackHandler { if (stack.size > 1) stack.removeAt(stack.lastIndex) else onClose() }
        androidx.compose.material3.Surface(Modifier.fillMaxSize()) {
            WordDetail(stack.last(), state, Modifier.fillMaxSize(), actions, onOpen = { stack.add(it) },
                       onBack = { if (stack.size > 1) stack.removeAt(stack.lastIndex) else onClose() })
        }
    }
}

/** A sentence whose English words can be tapped (one word at a time; punctuation stays with the word). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TappableText(text: String, onWord: (String) -> Unit, modifier: Modifier = Modifier,
                 style: androidx.compose.ui.text.TextStyle = MaterialTheme.typography.bodyLarge,
                 color: androidx.compose.ui.graphics.Color = androidx.compose.ui.graphics.Color.Unspecified,
                 fontWeight: androidx.compose.ui.text.font.FontWeight? = null,
                 toeicMarks: Boolean = false) {
    val toeic = LocalToeic.current
    FlowRow(modifier) {
        text.split(" ").filter { it.isNotEmpty() }.forEach { token ->
            val word = tappableWord(token)
            val mark = if (toeicMarks && word != null) toeic.tier(word)?.mark.orEmpty() else ""
            Text("$token$mark ", style = style, color = color, fontWeight = fontWeight,
                 modifier = if (word != null) Modifier.clickable { onWord(word) } else Modifier)
        }
    }
}

/** The word inside a token ("costs," → costs, "____" → null); one-letter tokens are not worth a card. */
fun tappableWord(token: String): String? =
    Regex("[A-Za-z][A-Za-z'-]*").find(token)?.value?.trim('\'', '-')?.lowercase()?.takeIf { it.length > 1 }
