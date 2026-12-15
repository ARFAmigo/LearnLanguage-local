package dev.learnlang.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import dev.learnlang.app.data.AppState
import dev.learnlang.app.data.Pack
import dev.learnlang.app.data.Question
import dev.learnlang.app.data.filledParagraphs
import dev.learnlang.app.data.zhFor
import dev.learnlang.app.data.zhTexts

private const val BLANK = "[[B1]]"
private val Correct: Color @Composable get() = Ink.Review.color
private val Wrong: Color @Composable get() = Ink.Mistake.color

private val GENRES = mapOf("email" to "Email", "notice" to "公告", "chat" to "聊天")
private val QTYPES = mapOf(
    "form_cloze" to "Part 5・句子填空",
    "context_cloze" to "Part 6・段落填空",
    "comprehension" to "Part 7・閱讀理解",
)

@Composable
fun PackListScreen(state: AppState, modifier: Modifier, onOpen: (Int) -> Unit) {
    LazyColumn(modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
               verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Text("綜合短文", style = MaterialTheme.typography.headlineSmall)
            Text("每篇練習填空與閱讀理解，長按生字可查詢。",style=MaterialTheme.typography.bodyMedium)
        }
        if (state.packs.isEmpty()) {
            item { Text("還沒有題包。按右上角同步，從 Mac 下載。") }
        }
        items(state.packs.sortedBy { p -> p.questions.all { it.id in state.answers } }, key = { it.id }) { p ->
            val done = p.questions.count { it.id in state.answers }
            Card(Modifier.fillMaxWidth().clickable { onOpen(p.id) }) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("${GENRES[p.genre] ?: p.genre}・${p.scene ?: ""}", style = MaterialTheme.typography.labelMedium,
                         color = MaterialTheme.colorScheme.primary)
                    Text(p.title ?: p.slug, style = MaterialTheme.typography.titleMedium)
                    Text(if (done == p.questions.size) "已完成 ✓" else "已答 $done / ${p.questions.size} 題",
                         style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

@Composable
fun PackScreen(
    pack: Pack,
    state: AppState,
    modifier: Modifier,
    onBack: () -> Unit,
    onAnswer: (Question, String) -> Unit,
    onLookup: (String, String?, Int?) -> Unit,
    openWord: (String) -> Unit = {},
) {
    val done = pack.questions.all { it.id in state.answers }   // every question answered: Chinese and word taps (#25)
    var picked by remember { mutableStateOf<Pair<String, String>?>(null) } // word to its sentence

    LazyColumn(modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
               verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item { TextButton(onClick = onBack) { Text("← 題包列表") } }
        item {
            Text("${GENRES[pack.genre] ?: pack.genre}・${pack.scene ?: ""}", style = MaterialTheme.typography.labelMedium,
                 color = MaterialTheme.colorScheme.primary)
            pack.title?.let { Text(it, style = MaterialTheme.typography.titleLarge) }
        }
        item {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                if (done) Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    ZhPending(pack.zhTexts(), state.zh)
                    pack.filledParagraphs().forEach { para ->
                        Column {
                            TappableText(para, openWord, toeicMarks = true)
                            ZhLine(state.zh.zhFor(para))
                        }
                    }
                    Text("點英文單字可以打開詞卡", style = MaterialTheme.typography.labelSmall)
                } else Column(Modifier.padding(16.dp)) {
                    Passage(pack, state.answers, onLongPress = { w, s -> picked = w to s })
                    Text("長按不熟的單字，可以加入待查。", style = MaterialTheme.typography.labelSmall,
                         modifier = Modifier.padding(top = 12.dp))
                }
            }
        }
        items(pack.questions, key = { it.id }) { q ->
            QuestionCard(q, state.answers[q.id], onAnswer, if (done) state.zh else null, openWord)
        }
    }

    picked?.let { (word, sentence) ->
        val known = state.words.firstOrNull { it.lemma.equals(word, ignoreCase = true) }
        val queued = state.lookups.any { it.rawWord.equals(word, ignoreCase = true) }
        AlertDialog(
            onDismissRequest = { picked = null },
            title = { Text(word) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (known != null) {
                        known.senses.take(4).forEach { s ->
                            Text("📖 ${s.pos ?: ""} ${s.meanings.joinToString("；")}")
                        }
                    } else {
                        Text("手機上還沒有這個字的資料。加入待查後，同步時會向 Mac 查字典。",
                             style = MaterialTheme.typography.bodySmall)
                    }
                    Text("原句：$sentence", style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                TextButton(enabled = !queued, onClick = { onLookup(word, sentence, pack.id); picked = null }) {
                    Text(if (queued) "已在待查清單" else "加入待查")
                }
            },
            dismissButton = { TextButton(onClick = { picked = null }) { Text("關閉") } },
        )
    }
}

/** Passage with the [[B1]] blank, evidence highlighting, and long-press word picking. */
@Composable
private fun Passage(pack: Pack, answers: Map<Int, String>, onLongPress: (String, String) -> Unit) {
    val cloze = pack.questions.firstOrNull { it.qtype == "context_cloze" }
    val clozeAnswered = cloze != null && cloze.id in answers
    val blankText = if (clozeAnswered) cloze!!.options[cloze.answer[0] - 'A'].text else "①＿＿＿"
    val evidence = pack.questions
        .filter { it.qtype == "comprehension" && it.id in answers }
        .mapNotNull { it.evidence }

    val text: AnnotatedString = buildAnnotatedString {
        val parts = pack.passage.split(BLANK)
        parts.forEachIndexed { i, part ->
            append(part)
            if (i < parts.lastIndex) {
                withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = if (clozeAnswered) Correct else Color.Unspecified,
                                    background = Color(0x33FFC107))) { append(blankText) }
            }
        }
        evidence.forEach { ev ->
            val start = toString().indexOf(ev)
            if (start >= 0) addStyle(SpanStyle(background = Color(0x5566BB6A)), start, start + ev.length)
        }
    }
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    Text(
        text,
        style = MaterialTheme.typography.bodyLarge,
        onTextLayout = { layout = it },
        modifier = Modifier.pointerInput(text) {
            detectTapGestures(onLongPress = { pos ->
                val l = layout ?: return@detectTapGestures
                val plain = text.text
                val offset = l.getOffsetForPosition(pos).coerceIn(0, (plain.length - 1).coerceAtLeast(0))
                wordAt(plain, offset)?.let { onLongPress(it, sentenceAt(plain, offset)) }
            })
        },
    )
}

private fun isWordChar(c: Char) = c.isLetter() || c == '\'' || c == '’' || c == '-'

private fun wordAt(text: String, offset: Int): String? {
    if (text.isEmpty() || !isWordChar(text[offset])) return null
    var s = offset
    var e = offset
    while (s > 0 && isWordChar(text[s - 1])) s--
    while (e < text.length && isWordChar(text[e])) e++
    return text.substring(s, e).trim('\'', '’', '-').takeIf { it.isNotEmpty() }
}

private fun sentenceAt(text: String, offset: Int): String {
    val stops = charArrayOf('.', '!', '?', '\n')
    var s = offset
    while (s > 0 && text[s - 1] !in stops) s--
    var e = offset
    while (e < text.length && text[e] !in stops) e++
    if (e < text.length && text[e] != '\n') e++
    return text.substring(s, e).trim()
}

@Composable
private fun QuestionCard(q: Question, chosen: String?, onAnswer: (Question, String) -> Unit,
                         zh: Map<String, String>? = null, openWord: (String) -> Unit = {}) {
    var selected by rememberSaveable(q.id) { mutableStateOf<String?>(null) }
    val answered = chosen != null

    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(QTYPES[q.qtype] ?: q.qtype, style = MaterialTheme.typography.labelMedium,
                 color = MaterialTheme.colorScheme.primary)
            if (zh != null && q.qtype == "comprehension") {
                TappableText(q.stem, openWord, style = MaterialTheme.typography.titleMedium)
                ZhLine(zh.zhFor(q.stem))
            } else Text(
                if (q.qtype == "context_cloze") "選出最適合填入短文空格 ① 的答案。" else q.stem.replace("____", "＿＿＿"),
                style = MaterialTheme.typography.titleMedium,
            )
            q.options.forEachIndexed { i, opt ->
                val letter = ('A' + i).toString()
                val isAnswer = letter == q.answer
                val border = when {
                    answered && isAnswer -> Correct
                    answered && letter == chosen -> Wrong
                    !answered && letter == selected -> MaterialTheme.colorScheme.primary
                    else -> MaterialTheme.colorScheme.outlineVariant
                }
                OutlinedCard(
                    modifier = Modifier.fillMaxWidth().clickable(enabled = !answered) { selected = letter },
                    border = androidx.compose.foundation.BorderStroke(if (border == MaterialTheme.colorScheme.outlineVariant) 1.dp else 2.dp, border),
                ) {
                    Column(Modifier.padding(12.dp)) {
                        Row {
                            Text("$letter. ", fontWeight = FontWeight.Bold)
                            if (zh != null) TappableText(opt.text, openWord, Modifier.weight(1f, fill = false),
                                                         style = MaterialTheme.typography.bodyMedium)
                            else Text(opt.text)
                            if (answered && isAnswer) Text("  ✓", color = Correct, fontWeight = FontWeight.Bold)
                            if (answered && letter == chosen && !isAnswer) Text("  ✗", color = Wrong, fontWeight = FontWeight.Bold)
                        }
                        if (zh != null) ZhLine(zh.zhFor(opt.text), small = true)
                        if (answered && !isAnswer && opt.reasonZh.isNotBlank()) {
                            Text(opt.reasonZh, style = MaterialTheme.typography.bodySmall,
                                 modifier = Modifier.padding(top = 4.dp))
                        }
                    }
                }
            }
            if (!answered) {
                Button(onClick = { selected?.let { onAnswer(q, it) } }, enabled = selected != null,
                       modifier = Modifier.fillMaxWidth()) { Text("送出答案") }
            } else {
                Text(if (chosen == q.answer) "答對了！" else "正確答案是 ${q.answer}",
                     color = if (chosen == q.answer) Correct else Wrong, fontWeight = FontWeight.Bold)
                Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.secondaryContainer, RoundedCornerShape(8.dp))
                           .padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("解析", style = MaterialTheme.typography.labelMedium)
                    Text(q.explanationZh, style = MaterialTheme.typography.bodyMedium)
                    q.evidence?.let { Text(if (zh != null) "原文證據：$it" else "原文證據（已在短文中標綠）：$it",
                                           style = MaterialTheme.typography.bodySmall) }
                }
            }
        }
    }
}
