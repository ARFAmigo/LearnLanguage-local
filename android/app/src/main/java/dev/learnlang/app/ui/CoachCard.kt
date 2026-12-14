package dev.learnlang.app.ui

import android.media.MediaPlayer
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.learnlang.app.R
import dev.learnlang.app.data.*
import java.time.LocalDate

internal val tracks = listOf(R.raw.p2_0, R.raw.p2_1, R.raw.p2_2, R.raw.p2_3, R.raw.p2_4,
    R.raw.p2_5, R.raw.p2_6, R.raw.p2_7, R.raw.p2_8, R.raw.p2_9,
    R.raw.p2_10, R.raw.p2_11, R.raw.p2_12, R.raw.p2_13, R.raw.p2_14)

@Composable
internal fun Listening(vm: AppViewModel, extras: List<PracticeSet>, selectedIds: List<Int>, close: () -> Unit) {
    val context = LocalContext.current
    val bank = remember { context.assets.open("listen.txt").bufferedReader().useLines { lines ->
        lines.map { it.split('|') }.toList()
    } }
    val size = selectedIds.size
    var picks by rememberSaveable { mutableStateOf("") }
    var submitted by rememberSaveable { mutableStateOf(false) }
    var index by rememberSaveable { mutableIntStateOf(0) }
    fun row(id: Int): List<String> {
        if (id < tracks.size) return bank[id]
        val q = extras.first { it.id == id }.questions.single()
        return listOf(q.text) + q.choices + listOf(q.key.toString(), q.note)
    }
    val ids = selectedIds
    val id = ids[index]
    val item = row(id)
    var player by remember { mutableStateOf<MediaPlayer?>(null) }
    var shadow by remember { mutableStateOf(false) }
    var played by remember(id) { mutableStateOf(false) }
    var error by remember { mutableStateOf(false) }
    DisposableEffect(id, submitted) { onDispose { player?.release(); player = null } }
    fun play(speed: Float) {
        player?.release()
        player = null
        error = runCatching {
            val mp = checkNotNull(if (id < tracks.size) MediaPlayer.create(context, tracks[id])
                else MediaPlayer.create(context, android.net.Uri.fromFile(java.io.File(context.filesDir, "exercise-$id.wav"))))
            player = mp
            mp.setOnCompletionListener { played = true }
            mp.playbackParams = mp.playbackParams.setSpeed(speed)
            mp.start()
        }.isFailure
    }
    AlertDialog(onDismissRequest = close, title = {
        Text(if (submitted) "答對 ${ids.indices.count { picks[it].toString() == row(ids[it])[4] }} / $size"
             else "Part 2  ·  ${index+1} / $size")
    }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(if (submitted) "第 ${index+1} 題　你選 ${picks[index]}，正解 ${item[4]}" else "先聽問題和三個回應，選出最適合的回答。")
            Row {
                Button(onClick = { play(1f) }) { Text("播放") }
                TextButton(onClick = { play(.85f) }) { Text("慢速 0.85×") }
            }
            if (error) Text("無法播放，請重試。")
            if (submitted) {
                Text(item[0], style = MaterialTheme.typography.titleMedium)
                "ABC".forEachIndexed { i, c -> Text("$c   ${item[i+1]}") }
                Text(item[5], color = MaterialTheme.colorScheme.primary)
                OutlinedButton(onClick = { player?.release(); player = null; shadow = true }) {
                    Text("精聽問句與正確回應")
                }
                if (shadow) ShadowDialog(vm, item[0] + "\n" + item[1 + (item[4].first()-'A')]) { shadow = false }
            } else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                "ABC".forEach { c ->
                    FilterChip(selected = picks.getOrNull(index) == c, enabled = played,
                        onClick = { picks = picks.take(index) + c + picks.drop(index+1) }, label = { Text("$c") })
                }
            }
            if (index > 0) TextButton(onClick = { index-- }) { Text("上一題") }
        }
    }, dismissButton = { TextButton(onClick = close) { Text(if (submitted) "關閉" else "放棄這組") } },
    confirmButton = {
        Button(enabled = submitted || picks.length > index, onClick = {
            if (index < size-1) index++
            else if (submitted) close()
            else {
                val results = ids.mapIndexed { i, n ->
                    ResultLog(LocalDate.now().toString(), audioLogId(n), "聽力應答", picks[i].toString() == row(n)[4])
                }
                submitted = true
                index = 0
                vm.coach { it.copy(log = it.log + results) }
            }
        }) { Text(if (index < size-1) "下一題" else if (submitted) "完成" else "交卷") }
    })
}

internal val phases = listOf("建立習慣", "文法基礎", "詞彙搭配", "情境聽力", "弱點加強", "綜合驗收")

@Composable
internal fun StudyRow(mark: String, ink: Ink, title: String, hint: String, action: String,
                      enabled: Boolean = true, onClick: () -> Unit) {
    val tone = ink.color
    Card(onClick = onClick, enabled = enabled, modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface,
            disabledContainerColor = MaterialTheme.colorScheme.surface, disabledContentColor = MaterialTheme.colorScheme.onSurface)) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.size(46.dp).background(tone.copy(alpha = .12f), RoundedCornerShape(14.dp)),
                contentAlignment = Alignment.Center) {
                Text(mark, color = tone, fontWeight = FontWeight.Bold)
            }
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(action, color = if (enabled) tone else MaterialTheme.colorScheme.onSurfaceVariant,
                 style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
fun CoachCard(state: AppState, vm: AppViewModel, openPart5: () -> Unit, openPlan: () -> Unit, openSkill: (String) -> Unit, openWriting: () -> Unit) {
    val c = state.coach
    var today by remember { mutableStateOf(LocalDate.now()) }
    LaunchedEffect(Unit) {
        while (true) {
            kotlinx.coroutines.delay(30_000)
            today = LocalDate.now()
        }
    }
    val date = today.toString()
    val days = c.calendar()
    val day = days.indexOf(c.paused?.let { LocalDate.parse(it) } ?: today)
    val log = c.activeLog()
    val done = log.filter { it.day == date }
    val weak = c.weak()
    val light = date in c.light
    val mins = if (light) 3 else c.minutes
    val (listen, grammar) = c.targets(day, light)
    val sentences = c.creditedSentences()[date] ?: 0
    val left = (grammar - sentences - done.count { !it.listening }).coerceAtLeast(0)
    val ears = (listen - done.count { it.listening }).coerceAtLeast(0)
    var dialog by rememberSaveable { mutableStateOf("") }
    val extras = c.exercises.filter { it.part == 2 }
    var selectedIds by rememberSaveable { mutableStateOf(intArrayOf()) }
    val openAudio = { n: Int ->
        val pool = extras.map { it.id } + tracks.indices
        selectedIds = c.audioOrder(pool, today).take(n).toIntArray()
        dialog = "audio"
    }
    val focus = c.focus(today, ears > 0)
    val recommended = focus?.takeIf { it.setBased && !light && (ears > 0 || state.part5Session?.submittedAt != null || state.part5Session == null) }
    val suggestWriting = day >= 0 && day % 2 == 0 && left > 0 && sentences == 0 && state.part5Session == null
    val total = grammar + listen
    val finished = total - ears - left
    val running = day >= 0 && c.paused == null
    val mint = Color(0xFF80E8CE)
    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(22.dp),
         colors = CardDefaults.cardColors(containerColor = Color(0xFF152F50), contentColor = Color.White)) {
        Column(Modifier.padding(horizontal = 20.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("TOEIC ${c.target}  ·  ${c.days} 天", color = mint, style = MaterialTheme.typography.labelLarge,
                     modifier = Modifier.weight(1f))
                TextButton(onClick = openPlan) { Text("規劃與進度 ›", color = Color.White) }
            }
            Text(when {
                c.paused != null -> "計畫暫停中"
                day < 0 -> "本期已結束"
                finished == total -> "今天的練習完成了！"
                else -> "第 ${day+1} 天  ·  ${phases[day*6/c.days]}"
            }, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            if (running) {
                Text("已完成 $finished / $total 題　·　約 $mins 分鐘", style = MaterialTheme.typography.bodyMedium)
                LinearProgressIndicator(progress = { finished.toFloat()/total }, modifier = Modifier.fillMaxWidth().height(7.dp),
                    color = mint, trackColor = Color(0xFF425D79))
                if (finished < total) {
                    if (suggestWriting) Text("用 1 句中翻英替代 1 題閱讀，練習自己組句。", color = mint)
                    else if (focus != null && !light) Text(focus.explanation, color = mint, style = MaterialTheme.typography.bodySmall)
                    Button(onClick = {
                        if (suggestWriting) openWriting()
                        else if (recommended != null) openSkill(recommended.skill)
                        else if (ears > 0) openAudio(ears)
                        else vm.practice(weak.isNotEmpty(), minOf(left, if (weak.isEmpty()) 10 else 3))
                    }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                       colors = ButtonDefaults.buttonColors(containerColor = mint, contentColor = Color(0xFF102C42))) {
                        Text(if (suggestWriting) "中翻英 · 1 句" else if (recommended != null) "加強${recommended.skill} · 1 組" else if (ears > 0) "開始聽力 · $ears 題" else if (weak.isNotEmpty()) "加強弱點" else "繼續 Part 5",
                             fontWeight = FontWeight.Bold)
                    }
                }
            }
            Spacer(Modifier.height(2.dp))
        }
    }
    Part5FocusCard(state, vm, openPart5)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("自主練習", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
        if (running) TextButton(onClick = { vm.coach { it.copy(light = if (light) it.light-date else it.light+date) } }) {
            Text(if (light) "恢復一般份量" else "改成 3 分鐘")
        }
    }
    if (!suggestWriting || !running) WritingEntry(c, openWriting)
    StudyRow("P2", Ink.Audio, "聽力應答", "${tracks.size+extras.size} 題 · 可慢速重聽", "選題數") { dialog = "size" }
    val session = state.part5Session?.takeIf { it.submittedAt == null }
    val fresh = Repository.unansweredPart5(state)
    StudyRow("P5", Ink.Grammar, "單句填空", when {
        session != null -> "已答 ${session.draft.size} / ${session.questionIds.size} 題"
        fresh > 0 -> "每組 ${minOf(fresh,state.part5Size)} 題 · 剩 $fresh 題"
        state.available5().isEmpty() -> "同步後取得題目"
        else -> "重練已完成的題目"
    }, if (session == null) "練習" else "繼續", state.available5().isNotEmpty(), openPart5)
    StudyRow("考", Ink.Reading, "模擬考", "照考試規則計時 · 迷你約 20 分鐘", "開始") { vm.openMock() }
    StudyRow("↺", Ink.Mistake, "Part 5 錯題", "錯題與沒把握 ${weak.size} 題", "查看") { dialog = "weak" }
    if (dialog == "size") AlertDialog(onDismissRequest = { dialog = "" }, title = { Text("聽力應答") },
        text = { Text("聽完問題與三個回答後作答，交卷再看逐字稿。") },
        confirmButton = { Button(onClick = { openAudio(3) }) { Text("練 3 題") } },
        dismissButton = { TextButton(onClick = { openAudio(5) }) { Text("練 5 題") } })
    if (dialog == "audio" && selectedIds.all { id -> id < tracks.size || extras.any { it.id == id } }) Listening(vm, extras, selectedIds.toList()) { dialog = "" }
    if (dialog == "weak") AlertDialog(onDismissRequest = { dialog = "" },
        title = { Text("錯題與沒把握") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Part 5 各考點 · 最近 12 題，每題算第一次作答（重做答對不會蓋掉）")
                    c.part5Evidence().forEach { (skill, rows) ->
                        val rate = rows.map { it.correct }.rate(skill)
                        Text("$skill　${rate.summary}",color = rate.tone())
                    }
                    if (weak.isEmpty()) Text("目前沒有待加強的 Part 5 題目。")
                    else Button(onClick = { dialog = ""; vm.practice(true, 5) }) { Text("練習弱點 · 最多 5 題") }
                    val questions = state.available5().flatMap { it.questions }.associateBy { it.id }
                    weak.forEach { r ->
                        questions[r.id]?.let { q ->
                            HorizontalDivider()
                            Text("${r.skill} · " + if (r.correct) "沒把握" else "答錯")
                            Text(q.stem)
                            Text(q.explanationZh)
                        }
                    }
            }
        }, confirmButton = { TextButton(onClick = { dialog = "" }) { Text("完成") } })
}

@Composable
private fun Part5FocusCard(state: AppState, vm: AppViewModel, resume: () -> Unit) {
    val pick = remember(state) { state.part5Focus() } ?: return
    val rate = pick.rate
    val open = state.part5Session?.let { it.submittedAt == null } == true
    val sample = state.available5().flatMap { it.questions }.find { it.id == pick.latest?.id }
    val newCount = pick.questions.count { it !in state.answers }
    var detail by rememberSaveable(rate.name, sample?.id) { mutableStateOf(false) }
    val accent = Ink.Reading.color
    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = accent.copy(alpha = .085f))) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Part 5　·　"+when {
                rate.n < 3 -> "先練看看，資料累積中"
                rate.label == "加強" -> "優先加強"
                else -> "建議複習"
            }, color = accent, style = MaterialTheme.typography.labelLarge)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(rate.name, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                Text("答對 ${rate.hits}/${rate.n}　${rate.percent}%", color = accent, fontWeight = FontWeight.Bold)
            }
            LinearProgressIndicator(progress = { rate.percent / 100f }, modifier = Modifier.fillMaxWidth().height(6.dp),
                color = accent, trackColor = accent.copy(alpha = .15f))
            Text("最近 ${rate.n} 題，答錯 ${pick.misses} 題、答對但沒把握 ${pick.unsure} 題。每題取最後一次。",
                style = MaterialTheme.typography.bodyMedium)
            lessons.find { it.title == rate.name }?.let { Text(it.rule, style = MaterialTheme.typography.bodyMedium) }
            if (sample != null) {
                TextButton(onClick = { detail = !detail }) {
                    Text(if (detail) "收起" else if (pick.latest?.correct == false) "看最近錯題與解析" else "看沒把握的題目")
                }
                if (detail) {
                    Text(sample.stem)
                    sample.options.getOrNull(sample.answer.first().code - 'A'.code)?.let {
                        Text("正解　${it.text}", color = Ink.Review.color, fontWeight = FontWeight.Bold)
                    }
                    Text(sample.explanationZh)
                }
            }
            if (open) Text("目前有未交卷的練習，會先保留你的作答。", style = MaterialTheme.typography.bodySmall)
            Button(onClick = { if (open) resume() else vm.topic(rate.name) }, modifier = Modifier.fillMaxWidth()) {
                Text(if (open) "繼續未完成的 Part 5" else "加強${rate.name} · ${pick.questions.size} 題（新題 $newCount）")
            }
        }
    }
}
