package dev.learnlang.app.ui

import androidx.compose.runtime.saveable.rememberSaveable
import android.content.Context
import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import dev.learnlang.app.data.*
import java.time.LocalDate
import kotlinx.serialization.encodeToString
import kotlinx.coroutines.delay

private val outcomes = mapOf("solo" to "無提示答對", "hint" to "提示完成", "sort" to "排序輔助",
    "fixed" to "訂正完成", "alt" to "改用參考寫法", "review" to "看解答複習", "check" to "待核對")

@Composable
fun WritingEntry(c: Coach, open: () -> Unit) {
    val n = c.writing.count { it.lang == "en" && it.day == LocalDate.now().toString() }
    StudyRow("寫", Ink.Review, "中翻英", if (n == 0) "自己寫、點詞或編號排序" else "今天已練 $n 句",
        if (n == 0) "練 1 句" else "再練習", onClick = open)
}

@Composable
fun WritingProgress(c: Coach, today: LocalDate, vm: AppViewModel) {
    val recent = c.writing.filter { it.lang == "en" && it.day in today.minusDays(6).toString()..today.toString() }
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("近 7 天中翻英　·　${recent.size} 句", style = MaterialTheme.typography.titleMedium)
            if (recent.isEmpty()) Text("從今日或題組練第一句，完成後會在這裡看到提示使用情況。")
            else {
                for ((key,label) in outcomes) {
                    val count = recent.count { it.result == key }
                    if (count > 0) {
                        Text("$label　$count 句")
                        LinearProgressIndicator(progress = { count.toFloat()/recent.size },
                            color = if (key == "solo") Ink.Review.color else Ink.Grammar.color,
                            modifier = Modifier.fillMaxWidth())
                    }
                }
                val weak = recent.filter { it.first == "error" }.mapNotNull { log ->
                    writingBank.find { it.id == log.task }?.topic
                }.groupingBy { it }.eachCount()
                if (weak.isNotEmpty()) Text("首次作答需訂正　"+weak.entries.joinToString("、") { "${it.key} ${it.value} 句" })
                val tips = recent.flatMap { row ->
                    writingBank.find { it.id == row.task }?.tips.orEmpty().filter { it.zh in row.usedTips }.map { it.lemma }
                }.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.take(4)
                if (tips.isNotEmpty()) Text("曾求助　"+tips.joinToString("、") { "${it.key} ×${it.value}" })
                Text("無提示僅指沒用 App 提示。待核對不計對錯，造句不混入多益正確率。", style = MaterialTheme.typography.bodySmall)
            }
            if (c.writingChecks.isNotEmpty()) {
                var expanded by rememberSaveable { mutableStateOf(false) }
                TextButton(onClick = { expanded = !expanded }) {
                    Text(if (expanded) "收起對照" else "查看本機待核對句子 · ${c.writingChecks.size}")
                }
                if (expanded) c.writing.asReversed().filter { it.uid in c.writingChecks }.take(10).forEach { row ->
                    val q = writingBank.find { it.id == row.task } ?: return@forEach
                    Text(q.zh, fontWeight = FontWeight.Bold)
                    Text("我的寫法　"+c.writingChecks[row.uid])
                    Text("參考句　"+q.answers.first())
                    TextButton(onClick = { vm.coach { it.copy(writingChecks = it.writingChecks - row.uid) } }) {
                        Text("看完並移除原文 · 不改分數")
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WritingScreen(state: AppState, vm: AppViewModel, modifier: Modifier, taskId: String? = null,
                  onSaved: (WritingLog) -> Unit = {}, close: () -> Unit) {
    val prefs = LocalContext.current.getSharedPreferences("writing-en", Context.MODE_PRIVATE)
    val today = LocalDate.now()
    val logs = state.coach.writing
    val count = logs.count { it.lang == "en" && it.day == today.toString() }
    val known = state.words.filter { it.status == "known" }.map { it.id }.toSet()
    val due = state.reviewItems.filter { it.wordId !in known && it.dueAt <= today.toString() && state.reviewedOn[it.id] != today.toString() }
        .map { it.lemma }.toSet()
    // 打基礎 (#23) names today's sentence; otherwise the usual pick
    fun next() = WritingDraft(taskId ?: state.coach.nextWriting(today, due).id)
    var draft by remember {
        val saved = runCatching { AppJson.decodeFromString<WritingDraft>(prefs.getString("draft","")!!) }.getOrNull()
        mutableStateOf(saved?.takeIf { d -> d.lang == "en" && writingBank.any { it.id == d.task } &&
            (taskId == null || d.task == taskId) &&
            logs.none { it.uid == d.uid } } ?: next())
    }
    BackHandler { close() }
    key(draft.uid) {
        val q = writingBank.first { it.id == draft.task }
        var field by remember { mutableStateOf(TextFieldValue(draft.text, TextRange(draft.text.length))) }
        val focus = LocalFocusManager.current
        val scroll = rememberScrollState()
        var strict by remember { mutableStateOf(prefs.getBoolean("strict",false)) }
        val started = remember { SystemClock.elapsedRealtime() }
        val base = remember { draft.seconds }
        fun seconds() = base + ((SystemClock.elapsedRealtime()-started)/1000).toInt()
        val saved = logs.any { it.uid == draft.uid }
        val original = draft.uid
        fun save() {
            if (draft.uid == original && !saved) prefs.edit().putString("draft",
                AppJson.encodeToString(draft.copy(seconds = seconds()))).apply()
        }
        LaunchedEffect(draft) { delay(250); save() }
        DisposableEffect(saved) {
            if (saved) prefs.edit().remove("draft").apply()
            onDispose { save() }
        }
        fun finish() {
            val log = WritingLog(q.id, LocalDate.now().toString(), draft.first, draft.outcome(),
                draft.help, seconds(), uid = draft.uid, usedTips = draft.hints)
            val local = if (draft.first == "check") draft.firstText.ifEmpty { draft.submitted } else draft.submitted
            vm.coach { c ->
                if (c.writing.any { it.uid == log.uid }) c else c.copy(writing = c.writing + log,
                    writingChecks = if (log.first == "check") c.writingChecks + (log.uid to local) else c.writingChecks)
            }
            onSaved(log)
        }
        fun insert(value: String) {
            val before = field.text.take(field.selection.min)
            val after = field.text.drop(field.selection.max)
            val prefix = before + (if (before.lastOrNull()?.isLetter() == true) " " else "") + value
            val text = prefix + (if (after.firstOrNull()?.isLetter() == true) " " else "") + after
            field = TextFieldValue(text, TextRange(prefix.length))
            draft = draft.copy(text = text)
        }
        val tiles = remember(draft.mode) { q.tiles(draft.mode == 2) }
        val sorted = draft.order.joinToString(" ") { tiles[it].text }
        val input = if (draft.mode == 0) field.text.trim() else sorted
        LaunchedEffect(draft.feedback, saved) { scroll.scrollTo(0) }
        Column(modifier.fillMaxSize().imePadding().verticalScroll(scroll).padding(horizontal = 18.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(onClick = close) { Text(if (saved) "‹ 返回" else "‹ 保存離開") }
                Text("今天 $count 句", Modifier.padding(top = 14.dp), color = Ink.Review.color)
            }
            Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Ink.Review.color.copy(alpha=.10f))) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val reason = when {
                        q.tips.any { it.lemma in due } -> "複習到期單字"
                        logs.any { it.task.substringBefore('-') == q.id.substringBefore('-') && it.task != q.id } -> "同句型換情境"
                        else -> "練 1 句就能收工"
                    }
                    Text("$reason　·　${q.topic}", color = Ink.Review.color, style = MaterialTheme.typography.labelLarge)
                    Text(q.zh, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                }
            }
            if (draft.feedback.isNotEmpty()) {
                val orderHint = q.orderHint(draft)
                val guide = q.guide()
                val change = if (draft.feedback == "error") q.correction(draft.submitted) else null
                var expanded by rememberSaveable(draft.feedback, draft.submitted) { mutableStateOf(false) }
                val match = if (draft.feedback == "ok") q.orderMatch(draft) else null
                val model = match?.sentence ?: orderHint?.model ?: q.answers.first()
                val alternative = match?.let { current ->
                    q.orderModels().firstOrNull { it.parts != current.parts }
                }
                val title = when {
                    orderHint != null -> "順序不符 · 這次沒答對"
                    draft.feedback == "ok" && draft.first != "ok" -> "已訂正 · 不算首次答對"
                    match != null -> "排序正確"
                    draft.feedback == "ok" -> "答對了　·　"+outcomes[draft.outcome()]
                    draft.feedback == "error" -> "改一個地方就好"
                    draft.feedback == "show" -> "一起拆解這句話"
                    else -> "這種寫法待核對，不計對錯"
                }
                val accent = if (orderHint != null || change != null) Ink.Reading.color else Ink.Review.color
                Text(title, style = MaterialTheme.typography.titleMedium, color = accent)
                if (draft.mode != 0 && draft.submitted.isNotEmpty()) {
                    Text("你的順序　"+draft.order.joinToString(" → ") { (it+1).toString() },
                        style = MaterialTheme.typography.labelLarge)
                }
                if (draft.submitted.isNotEmpty()) Text(match?.sentence ?: draft.submitted, style = MaterialTheme.typography.titleLarge)
                Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = accent.copy(alpha=.09f))) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        when {
                            orderHint != null -> {
                                Text("第 ${orderHint.keep+1} 格　${orderHint.selected} → ${orderHint.suggested}",
                                    color = accent, fontWeight = FontWeight.Bold)
                                Text(orderHint.why)
                            }
                            match != null -> {
                                Text("為什麼這樣排可以？", color = accent, fontWeight = FontWeight.Bold)
                                Text(match.why)
                                Text(match.parts.joinToString("  /  ") { q.chunks[it].text },
                                    fontWeight = FontWeight.Bold)
                            }
                            change != null -> {
                                Text("${change.first} → ${change.second}", color = accent,
                                    style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                                Text(guide.why)
                            }
                            else -> {
                                Text("參考句怎麼組", color = accent, fontWeight = FontWeight.Bold)
                                Text(guide.pattern)
                                if (draft.feedback != "ok") Text(guide.why)
                            }
                        }
                    }
                }
                if (!saved && draft.feedback in listOf("error", "check")) {
                    Button(modifier = Modifier.fillMaxWidth(), onClick = {
                        // after an unlisted ("check") answer the retry is a choice, not a hint
                        draft = draft.copy(feedback = "", help = if (draft.feedback == "check") draft.help else maxOf(1,draft.help),
                            order = orderHint?.let { draft.order.take(it.keep) } ?: draft.order)
                    }) { Text(if (orderHint == null) "再寫一次" else "從第 ${orderHint.keep+1} 格重排") }
                }
                if (saved || draft.feedback == "show" || (draft.feedback == "check" && orderHint == null) || expanded) {
                    if (match == null) {
                        Text("參考句", style = MaterialTheme.typography.labelLarge)
                        Text(model, style = MaterialTheme.typography.titleLarge)
                    }
                    if (draft.feedback == "check") Text("這是其中一種說法。請比對意思和語序，其他寫法也可能成立。")
                    OutlinedButton(onClick = { vm.speak(model) }) {
                        Text(if (match == null) "聽參考句" else "聽我的排法")
                    }
                    if (alternative != null) {
                        Text("另一種正確排法", color = Ink.Grammar.color, fontWeight = FontWeight.Bold)
                        Text(alternative.sentence, style = MaterialTheme.typography.titleMedium)
                        Text(alternative.why, style = MaterialTheme.typography.bodyMedium)
                    }
                }
                TextButton(onClick = { expanded = !expanded }) {
                    Text(if (expanded) "收起詳解" else "看句型拆解與另一個例子")
                }
                if (expanded) {
                    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            if (change != null || orderHint != null) Text("基本句型　"+guide.pattern, color = Ink.Grammar.color)
                            if (match == null) Text(q.chunks.joinToString("  /  ") { it.text }, fontWeight = FontWeight.Bold)
                            if (orderHint != null || draft.feedback == "ok") Text(guide.why)
                            Text("換個例子", color = Ink.Review.color, fontWeight = FontWeight.Bold)
                            Text(guide.example)
                            Text(guide.meaning)
                            TextButton(onClick = { vm.speak(guide.example.substringAfter("→ ").substringAfter("= ")) }) {
                                Text("聽例句")
                            }
                        }
                    }
                }
                if (saved) {
                    Text("已保存 · 今天已練 $count 句", color = Ink.Review.color)
                    Button(onClick = close, modifier = Modifier.fillMaxWidth()) { Text("今天先到這裡") }
                    if (count < 3 && taskId == null) TextButton(onClick = { draft = next() }) { Text("再試一句") }
                } else {
                    OutlinedButton(onClick = { finish() }) {
                        Text(when (draft.feedback) {
                            "error" -> "看解答並完成"
                            "check" -> "留在本機待核對並完成"
                            else -> "保存並完成"
                        })
                    }
                }
            } else {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("自己寫","詞組排序","單字排序").forEachIndexed { n, name ->
                        FilterChip(selected = draft.mode == n, onClick = {
                            focus.clearFocus(); draft = draft.switch(n)
                        }, label = { Text(name) })
                    }
                }
                if (draft.mode == 0) {
                    OutlinedTextField(field, { if (it.text.length <= 500) {
                        field = it; draft = draft.copy(text = it.text)
                    } }, modifier = Modifier.fillMaxWidth(), minLines = 2, maxLines = 5,
                        keyboardOptions = KeyboardOptions(autoCorrectEnabled = !strict),
                        placeholder = { Text("輸入英文，或點下方中文找單字") })
                    Text("點中文找提示　·　首字母 → 原形 → 搭配", style = MaterialTheme.typography.bodySmall)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (tip in q.tips) {
                            val n = draft.hints[tip.zh] ?: 0
                            AssistChip(onClick = { draft = draft.reveal(tip.zh, minOf(3,n+1)) },
                                label = { Text(tip.zh + when (n) {
                                    0 -> ""
                                    1 -> "　"+tip.lemma.first()+"_".repeat(tip.lemma.length-1)
                                    else -> "　"+tip.lemma
                                }) })
                        }
                    }
                    for (tip in q.tips) {
                        val level = draft.hints[tip.zh] ?: 0
                        if (level >= 2) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            OutlinedButton(onClick = { insert(tip.lemma) }) { Text("插入 "+tip.lemma) }
                            TextButton(onClick = { vm.speak(tip.lemma) }) { Text("發音") }
                            if (level == 2) TextButton(onClick = { draft = draft.reveal(tip.zh,3) }) { Text("看搭配") }
                            else Text(tip.phrase, color = Ink.Reading.color)
                        }
                    }
                } else {
                    Text(sorted.ifEmpty { "依序點選下方編號" }, minLines = 2, style = MaterialTheme.typography.titleLarge)
                    Text("你的順序　"+draft.order.joinToString(" → ") { (it+1).toString() }.ifEmpty { "尚未選擇" },
                        style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        tiles.forEachIndexed { i, tile ->
                            OutlinedButton(enabled = i !in draft.order, onClick = { draft = draft.copy(order = draft.order+i) },
                                contentPadding = PaddingValues(horizontal = 12.dp)) { Text("${i+1}  ${tile.text}") }
                        }
                    }
                    Row {
                        TextButton(onClick = { draft = draft.copy(order = draft.order.dropLast(1)) }) { Text("復原") }
                        TextButton(onClick = { draft = draft.copy(order = emptyList()) }) { Text("重新排列") }
                    }
                }
                Button(modifier = Modifier.fillMaxWidth(), enabled = input.isNotBlank() &&
                    (draft.mode == 0 || draft.order.size == tiles.size), onClick = {
                    focus.clearFocus()
                    val result = q.evaluate(draft) ?: return@Button
                    draft = result
                    if (result.feedback == "ok") finish()
                }) { Text("確認答案") }
                TextButton(onClick = {
                    focus.clearFocus()
                    draft = draft.copy(first = draft.first.ifEmpty { "show" }, feedback = "show", submitted = input, help = 5)
                }) { Text("看參考句 · 僅作複習") }
                if (draft.mode == 0) {
                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Switch(strict, { strict = it; prefs.edit().putBoolean("strict",it).apply() })
                        Text("　拼字挑戰", style = MaterialTheme.typography.labelLarge)
                    }
                    Text("開啟後會要求鍵盤停用自動修正，部分鍵盤仍會提供建議。", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}
