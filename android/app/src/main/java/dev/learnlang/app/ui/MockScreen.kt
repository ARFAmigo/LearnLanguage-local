package dev.learnlang.app.ui

import android.content.Context
import android.media.MediaPlayer
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.learnlang.app.data.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.File
import kotlin.coroutines.resume

@Composable
fun MockScreen(state: AppState, vm: AppViewModel, modifier: Modifier) {
    val session by vm.mock.collectAsStateWithLifecycle()
    val s = session
    when {
        s == null -> MockStart(state, vm, modifier)
        s.phase == MockPhase.Done -> MockResult(s, modifier) { vm.closeMock() }
        else -> MockRunning(s, vm, modifier)
    }
}

// ── start page ───────────────────────────────────────────────────────────────

private class MockBank(val part2: List<Part2Source>, val sets: List<PracticeSet>, val part5: List<Part5Source>)

@Composable
private fun rememberBank(state: AppState): MockBank {
    val context = LocalContext.current
    return remember(state.coach.exercises, state.part5Items, state.coach.reports, state.coach.blocked) {
        fun hasFile(id: Int) = File(context.filesDir, "exercise-$id.wav").exists()
        val builtIn = context.assets.open("listen.txt").bufferedReader().useLines { lines ->
            lines.mapIndexed { i, line ->
                val r = line.split('|')
                Part2Source(i, r[0], r.slice(1..3), r[4].first(), r[5], "track:$i")
            }.toList()
        }.take(tracks.size)
        val extras = state.coach.exercises.filter { it.part == 2 && hasFile(it.id) }.map { e ->
            val q = e.questions.single()
            Part2Source(e.id, q.text, q.choices, q.key, q.note, "file:exercise-${e.id}.wav")
        }
        val sets = readSets(context.assets.open("sets.txt").bufferedReader().use { it.readLines() }) +
            state.coach.exercises.filter { it.part in 3..7 && (!it.audio || hasFile(it.id)) }
        val part5 = state.available5().flatMap { p -> p.questions.map { Part5Source(it, p.title ?: "綜合") } }
        MockBank(builtIn + extras, sets, part5)
    }
}

@Composable
private fun MockStart(state: AppState, vm: AppViewModel, modifier: Modifier) {
    val bank = rememberBank(state)
    val answered = state.answers.keys
    BackHandler { vm.closeMock() }
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
           verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("模擬考", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
            TextButton(onClick = vm::closeMock) { Text("返回") }
        }
        Text("照多益的格式和規則作答（不含 Part 1）。聽力音檔會一路播下去，不能暫停；閱讀合併倒數計時，時間到自動交卷。",
             style = MaterialTheme.typography.bodyMedium)
        Text("作答時可以按「已答題目」回去改答案，再按「回到目前作答」回來。考完只顯示各 Part 答對幾題，不換算多益分數。",
             style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        for (kind in MockKind.entries) {
            val preview = remember(bank, kind) {
                buildMock(kind, bank.part2, bank.sets, bank.part5, state.coach, answered, kotlin.random.Random(0))
            }
            val full = kind.counts.entries.sumOf { (part, n) -> if (part in listOf(2, 5)) n else n * (if (part == 6) 4 else 3) }
            val count = preview.questions.size
            val minutes = (preview.readingSeconds + preview.listening.sumOf { it.gapSeconds + 30 }) / 60
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(kind.label, style = MaterialTheme.typography.titleMedium)
                    Text(kind.note, style = MaterialTheme.typography.bodySmall)
                    Text("$count 題（聽力 ${preview.listeningCount}、閱讀 ${preview.readingCount}）・約 ${minutes.coerceAtLeast(1)} 分鐘",
                         style = MaterialTheme.typography.bodyMedium)
                    if (count < full) Text("目前題目還不夠，正式份量是 $full 題。題庫補齊前先用現有的題目。",
                        style = MaterialTheme.typography.bodySmall, color = Ink.Reading.color)
                    if (preview.previouslySeen > 0) Text("其中 ${preview.previouslySeen} 題你做過，結果會偏高。",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Button(enabled = count > 0, onClick = {
                        vm.startMock(buildMock(kind, bank.part2, bank.sets, bank.part5, state.coach, answered))
                    }) { Text("開始") }
                }
            }
        }
    }
}

// ── answering ────────────────────────────────────────────────────────────────

@Composable
private fun MockRunning(s: MockSession, vm: AppViewModel, modifier: Modifier) {
    val context = LocalContext.current
    var listOpen by remember { mutableStateOf(false) }
    var quit by remember { mutableStateOf(false) }
    var submit by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    BackHandler { quit = true }

    // Listening: play the current group's audio, then its answer time, then move on (never pauses).
    if (s.phase == MockPhase.Listening) {
        val group = s.exam.listening[s.listenAt]
        LaunchedEffect(s.listenAt) {
            status = "播放中…"
            val played = playAudio(context, group.audio)
            if (!played) status = "音檔無法播放"
            for (left in group.gapSeconds downTo 1) {
                status = (if (played) "" else "音檔無法播放・") + "作答時間 $left 秒"
                delay(1000)
            }
            if (s.listenAt == s.exam.listening.lastIndex && s.exam.reading.isEmpty()) vm.finishMock()
            else vm.updateMock { it.nextListening() }
        }
    } else {
        LaunchedEffect(s.readingEndsAt) {
            while (true) {
                val left = s.readingLeft()
                status = "剩下 ${left / 60}:%02d".format(left % 60)
                if (left == 0) { vm.finishMock(); break }
                delay(1000)
            }
        }
    }

    val groups = s.groups
    val shown = s.shown.coerceIn(groups.indices)
    val group = groups[shown]
    val numbers = group.questions.let { if (it.size == 1) "第 ${it[0].no} 題" else "第 ${it.first().no}–${it.last().no} 題" }
    Column(modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
            Column(Modifier.weight(1f)) {
                Text((if (s.phase == MockPhase.Listening) "聽力" else "閱讀") + "・Part ${group.part}・$numbers",
                     style = MaterialTheme.typography.titleMedium)
                Text(status, style = MaterialTheme.typography.bodySmall, color = Ink.Audio.color)
            }
            OutlinedButton(onClick = { listOpen = true }) { Text("已答題目") }
        }
        if (s.viewing != null && s.viewing != s.current) {
            Card(Modifier.fillMaxWidth().padding(vertical = 6.dp),
                 colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
                Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(if (s.phase == MockPhase.Listening) "回頭修改中，音檔仍在播第 ${groups[s.current].questions.first().no} 題"
                         else "回頭修改中", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                    Button(onClick = { vm.updateMock { it.copy(viewing = null) } }) { Text("回到目前作答") }
                }
            }
        }
        HorizontalDivider()
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState(), enabled = true).padding(vertical = 12.dp),
               verticalArrangement = Arrangement.spacedBy(12.dp)) {
            key(s.phase, shown) { GroupView(group, s.picks) { no, letter -> vm.updateMock { it.pick(no, letter) } } }
        }
        if (s.phase == MockPhase.Reading) {
            Row(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(onClick = { submit = true }, modifier = Modifier.weight(1f)) { Text("交卷") }
                if (s.viewing == null && s.frontier < groups.lastIndex) {
                    Button(onClick = { vm.updateMock { it.nextReading() } }, modifier = Modifier.weight(1f)) { Text("下一題") }
                }
            }
        } else {
            Text("聽完會自動進入下一題。", style = MaterialTheme.typography.bodySmall,
                 color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 10.dp))
        }
    }

    if (listOpen) AnsweredList(s, onPick = { index -> vm.updateMock { it.copy(viewing = index) }; listOpen = false },
        onClose = { listOpen = false }, onSubmit = { listOpen = false; submit = true })
    if (submit) {
        val left = s.exam.reading.flatMap { it.questions }.count { it.no !in s.picks }
        AlertDialog(onDismissRequest = { submit = false }, title = { Text("交卷？") },
            text = { Text(if (left == 0) "閱讀題都答完了。" else "還有 $left 題沒作答，沒作答的不計分。剩下的時間：${s.readingLeft() / 60} 分。") },
            confirmButton = { TextButton(onClick = { submit = false; vm.finishMock() }) { Text("交卷") } },
            dismissButton = { TextButton(onClick = { submit = false }) { Text("繼續作答") } })
    }
    if (quit) AlertDialog(onDismissRequest = { quit = false }, title = { Text("離開模考？") },
        text = { Text("模考不能暫停，離開會放棄這次作答，不會留下紀錄。") },
        confirmButton = { TextButton(onClick = { quit = false; vm.closeMock() }) { Text("放棄並離開") } },
        dismissButton = { TextButton(onClick = { quit = false }) { Text("繼續考") } })
}

/** Every question reached so far in this section, with the chosen answer; tap one to go back to it. */
@Composable
private fun AnsweredList(s: MockSession, onPick: (Int) -> Unit, onClose: () -> Unit, onSubmit: () -> Unit) {
    val reached = s.groups.take(s.current + 1)
    AlertDialog(onDismissRequest = onClose, title = { Text("已答題目") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("點題目跳回去修改。" + if (s.phase == MockPhase.Listening) "音檔不會停。" else "",
                 style = MaterialTheme.typography.bodySmall)
            reached.forEachIndexed { index, g ->
                g.questions.forEach { q ->
                    val pick = s.picks[q.no]
                    Row(Modifier.fillMaxWidth().clickable { onPick(index) }.padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text("第 ${q.no} 題", Modifier.width(72.dp), fontWeight = FontWeight.Bold)
                        Text("Part ${q.part}", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                        Text(pick?.toString() ?: "未作答", color = if (pick == null) Ink.Mistake.color else Ink.Review.color,
                             fontWeight = FontWeight.Bold)
                    }
                    HorizontalDivider()
                }
            }
        }
    }, confirmButton = { TextButton(onClick = onClose) { Text("回到目前作答") } },
       dismissButton = { if (s.phase == MockPhase.Reading) TextButton(onClick = onSubmit) { Text("交卷") } })
}

@Composable
private fun GroupView(g: MockGroup, picks: Map<Int, Char>, onPick: (Int, Char) -> Unit) {
    when (g.part) {
        2 -> {
            val q = g.questions.single()
            Text("${q.no}. 請聽問題和三個回應，選出最適合的回答。", style = MaterialTheme.typography.bodyLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                q.choices.indices.forEach { i ->
                    val letter = 'A' + i
                    Choice("($letter)", picks[q.no] == letter, Modifier.weight(1f)) { onPick(q.no, letter) }
                }
            }
        }
        else -> {
            if (g.part in 3..4) Text(if (g.part == 3) "請聽一段對話，回答下面的問題。" else "請聽一段獨白，回答下面的問題。",
                                     style = MaterialTheme.typography.bodyMedium)
            if (g.passage.isNotBlank() && g.part >= 6) {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                    Text(g.passage, Modifier.padding(14.dp), style = MaterialTheme.typography.bodyMedium, lineHeight = 22.sp)
                }
            }
            g.questions.forEach { q ->
                Text("${q.no}. " + q.text.replace("____", "＿＿＿"), style = MaterialTheme.typography.titleSmall)
                q.choices.forEachIndexed { i, text ->
                    val letter = 'A' + i
                    Choice("($letter) $text", picks[q.no] == letter, Modifier.fillMaxWidth()) { onPick(q.no, letter) }
                }
            }
        }
    }
}

@Composable
private fun Choice(text: String, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    OutlinedCard(onClick = onClick, modifier = modifier,
        border = BorderStroke(if (selected) 2.dp else 1.dp,
            if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant),
        colors = CardDefaults.outlinedCardColors(containerColor =
            if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface)) {
        Text(text, Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
             fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal)
    }
}

/** Plays one recording to the end. False when it cannot be played (the test goes on anyway). */
private suspend fun playAudio(context: Context, audio: String?): Boolean {
    val player = runCatching {
        when {
            audio == null -> null
            audio.startsWith("track:") -> MediaPlayer.create(context, tracks[audio.substringAfter(':').toInt()])
            audio.startsWith("set:") -> MediaPlayer.create(context, recordings[audio.substringAfter(':').toInt()])
            else -> File(context.filesDir, audio.substringAfter(':')).takeIf { it.exists() }
                ?.let { MediaPlayer.create(context, android.net.Uri.fromFile(it)) }
        }
    }.getOrNull() ?: return false
    return suspendCancellableCoroutine { cont ->
        player.setOnCompletionListener { runCatching { it.release() }; if (cont.isActive) cont.resume(true) }
        player.setOnErrorListener { mp, _, _ -> runCatching { mp.release() }; if (cont.isActive) cont.resume(false); true }
        cont.invokeOnCancellation { runCatching { player.stop(); player.release() } }
        player.start()
    }
}

// ── results ──────────────────────────────────────────────────────────────────

@Composable
private fun MockResult(s: MockSession, modifier: Modifier, close: () -> Unit) {
    val exam = s.exam
    val parts = exam.partScores(s.picks)
    val right = parts.sumOf { it.correct }
    var showAll by rememberSaveable { mutableStateOf(false) }
    BackHandler { close() }
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
           verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(exam.kind.label + "・成績", style = MaterialTheme.typography.headlineSmall)
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text("$right", fontSize = 40.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                    Text("  / ${exam.questions.size} 題答對", style = MaterialTheme.typography.titleMedium,
                         modifier = Modifier.padding(bottom = 8.dp))
                }
                for (listening in listOf(true, false)) {
                    val (c, t) = MockRecord("", "", parts).section(listening)
                    if (t > 0) Text("${if (listening) "聽力" else "閱讀"}　$c / $t（${c * 100 / t}%）",
                                    color = if (listening) Ink.Audio.color else Ink.Grammar.color, fontWeight = FontWeight.Bold)
                }
                parts.forEach { p ->
                    Row { Text("Part ${p.part}", Modifier.weight(1f)); Text("${p.correct} / ${p.total}") }
                    LinearProgressIndicator(progress = { if (p.total == 0) 0f else p.correct.toFloat() / p.total },
                                            modifier = Modifier.fillMaxWidth().height(6.dp))
                }
                if (exam.readingCount > 0) {
                    Text("閱讀用時 ${s.readingUsedSec / 60}:%02d／限時 ${exam.readingSeconds / 60} 分".format(s.readingUsedSec % 60),
                         style = MaterialTheme.typography.bodySmall)
                }
                if (exam.previouslySeen > 0) Text("其中 ${exam.previouslySeen} 題之前做過，這次結果可能偏高。",
                    style = MaterialTheme.typography.bodySmall)
                Text("不換算多益分數。各 Part 的答對率會用來微調接下來 30 天的聽力和閱讀比例；" +
                     "要依分數調整計畫，請到「規劃 → 設定」填官方或試題本成績。", style = MaterialTheme.typography.bodySmall,
                     color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Button(onClick = close, modifier = Modifier.fillMaxWidth()) { Text("完成") }

        val wrong = exam.questions.filter { s.picks[it.no] != it.key }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(if (showAll) "全部詳解" else "答錯與沒作答 ${wrong.size} 題", style = MaterialTheme.typography.titleMedium,
                 modifier = Modifier.weight(1f))
            TextButton(onClick = { showAll = !showAll }) { Text(if (showAll) "只看錯題" else "看全部") }
        }
        (if (showAll) exam.questions else wrong).forEach { q -> ReviewCard(q, s.picks[q.no]) }
    }
}

@Composable
private fun ReviewCard(q: MockQuestion, pick: Char?) {
    val ok = pick == q.key
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row {
                Text("第 ${q.no} 題・Part ${q.part}", Modifier.weight(1f), fontWeight = FontWeight.Bold)
                Text(when { pick == null -> "沒作答"; ok -> "✓ 答對"; else -> "✗ 你選 $pick" },
                     color = when { pick == null -> MaterialTheme.colorScheme.onSurfaceVariant; ok -> Ink.Review.color; else -> Ink.Mistake.color })
            }
            Text(q.text.replace("____", "＿＿＿"), style = MaterialTheme.typography.bodyLarge)
            q.choices.forEachIndexed { i, text ->
                val letter = 'A' + i
                Text("($letter) $text" + if (letter == q.key) "　✓ 正解" else "",
                     color = when { letter == q.key -> Ink.Review.color; letter == pick -> Ink.Mistake.color
                                    else -> MaterialTheme.colorScheme.onSurface },
                     fontWeight = if (letter == q.key) FontWeight.Bold else FontWeight.Normal)
            }
            if (q.note.isNotBlank()) Text(q.note, style = MaterialTheme.typography.bodySmall,
                                          color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
