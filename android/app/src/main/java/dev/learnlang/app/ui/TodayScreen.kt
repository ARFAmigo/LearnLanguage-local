package dev.learnlang.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.learnlang.app.data.*
import java.time.LocalDate

/**
 * Today (#4): three steps and one button. Word recall, the plan's main practice, then one sentence or a second
 * look at the least sure question. When all three are done the page says so and adds nothing more.
 */
@Composable
fun TodayScreen(state: AppState, modifier: Modifier, vm: AppViewModel,
                openWriting: () -> Unit, openBasicsWriting: (String) -> Unit, openSkill: (String) -> Unit, openPractice: () -> Unit, openProgress: () -> Unit,
                onGrade: (ReviewItem, Boolean) -> Unit, onOpenPlacement: () -> Unit, onOpenPart5: () -> Unit) {
    val c = state.coach
    var today by remember { mutableStateOf(LocalDate.now()) }
    LaunchedEffect(Unit) {
        while (true) {
            kotlinx.coroutines.delay(30_000)
            today = LocalDate.now()
        }
    }
    val date = today.toString()
    val known = state.words.filter { it.status == "known" }.map { it.id }.toSet()
    val due = state.reviewItems.filter { it.dueAt <= date && state.reviewedOn[it.id] != date && it.wordId !in known }
    val reviewedToday = state.reviewedOn.count { it.value == date }
    val steps = remember(c, due.size, reviewedToday, date) { c.stepsFor(today, due.size, reviewedToday) }
    val basics = c.studyFocus == StudyFocus.BASICS
    val usage = remember(c, date) { c.basicsTasks(today) }
    val next = steps.next()
    val day = c.calendar().indexOf(c.paused?.let { LocalDate.parse(it) } ?: today)
    val running = day >= 0 && c.paused == null
    val light = date in c.light
    val days = remember(c, state.reviewedOn, date) { c.activeDays(today, state.reviewedOn.values) }
    var wordsOpen by rememberSaveable { mutableStateOf(false) }
    var reviewOpen by rememberSaveable { mutableStateOf(false) }
    var listenOpen by rememberSaveable { mutableStateOf(false) }
    var focusMenu by remember { mutableStateOf(false) }
    var audio by rememberSaveable { mutableStateOf(intArrayOf()) }
    val extras = c.exercises.filter { it.part == 2 }

    fun startMain() {
        val main = steps[1]
        val (listen, _) = c.targets(day.coerceAtLeast(0), light)
        val heard = c.activeLog().filter { it.day == date && it.listening }.distinctBy { it.id }.size
        val ears = (listen - heard).coerceAtLeast(0)
        val left = main.target - main.done - ears
        val focus = c.focus(today, ears > 0)
        val set = focus?.takeIf { it.setBased && !light && (ears > 0 || state.part5Session?.submittedAt != null || state.part5Session == null) }
        when {
            set != null -> openSkill(set.skill)
            ears > 0 -> audio = c.audioOrder(extras.map { it.id } + tracks.indices, today).take(ears).toIntArray()
            // a normal set: weak skills get a capped share, mixed with other types (#10)
            else -> vm.practice(false, minOf(left.coerceAtLeast(1), 10))
        }
    }
    fun start(step: TodayStep) = when (step.kind) {
        StepKind.Words -> wordsOpen = true
        StepKind.Main -> startMain()
        StepKind.Writing -> if (basics) openBasicsWriting(usage.second.id) else openWriting()
        StepKind.Review -> reviewOpen = true
        StepKind.Listen -> listenOpen = true
    }

    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
           verticalArrangement = Arrangement.spacedBy(14.dp)) {
        val mint = Color(0xFF80E8CE)
        Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(22.dp),
             colors = CardDefaults.cardColors(containerColor = Color(0xFF152F50), contentColor = Color.White)) {
            Column(Modifier.padding(horizontal = 20.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) {
                        Text("今日重點：" + (if (basics) "打基礎" else "多益 ${c.target}") + " ▾", color = mint,
                             style = MaterialTheme.typography.labelLarge,
                             modifier = Modifier.clickable { focusMenu = true }.padding(vertical = 4.dp))
                        DropdownMenu(expanded = focusMenu, onDismissRequest = { focusMenu = false }) {
                            DropdownMenuItem(text = { Text("多益（目標 TOEIC ${c.target}）") }, onClick = {
                                focusMenu = false; vm.coach { it.copy(studyFocus = StudyFocus.TOEIC) } })
                            DropdownMenuItem(text = { Text("打基礎（每天練一個用法）") }, onClick = {
                                focusMenu = false; vm.coach { it.copy(studyFocus = StudyFocus.BASICS) } })
                        }
                    }
                    Text("近 7 天練了 $days 天", color = mint, style = MaterialTheme.typography.labelLarge)
                }
                Text(when {
                    c.paused != null -> "計畫暫停中"
                    day < 0 -> "本期計畫已結束"
                    steps.allDone() -> "今天完成了，可以休息"
                    basics -> "今天練「${usage.first.topic}」，3 步約 10 分鐘"
                    else -> "今天 3 步，約 ${if (light) 3 else c.minutes} 分鐘"
                }, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                if (running && !steps.allDone() && next != null) {
                    Button(onClick = { start(next) }, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                           colors = ButtonDefaults.buttonColors(containerColor = mint, contentColor = Color(0xFF102C42))) {
                        Text((if (steps.any { it.done > 0 }) "繼續 · " else "開始 · ") + next.title, fontWeight = FontWeight.Bold)
                    }
                }
                if (!running) TextButton(onClick = openProgress) { Text("到「進度」恢復或重新開始 ›", color = Color.White) }
            }
        }

        if (running) {
            steps.forEachIndexed { i, step -> StepRow(i + 1, step, step == next) { start(step) } }
            if (wordsOpen && due.isNotEmpty() && !steps[0].complete) {
                Text("單字回想 · 還有 ${steps[0].target - steps[0].done} 張", style = MaterialTheme.typography.titleSmall)
                ReviewCard(due.first(), state, onGrade)
            }
            if (steps.allDone()) DoneCard(c.todaySummary(today), openPractice)
            if (!basics) TextButton(onClick = { vm.coach { it.copy(light = if (light) it.light - date else it.light + date) } }) {
                Text(if (light) "恢復一般份量" else "今天只有 3 分鐘？改成 3 分鐘版")
            }
        }
        if (state.level == null) OutlinedButton(onClick = onOpenPlacement) { Text("英文分級測驗 · 約 3 分鐘") }
    }

    if (audio.isNotEmpty()) Listening(vm, extras, audio.toList()) { audio = intArrayOf() }
    if (listenOpen) BasicsListenDialog(vm, usage.first,
        onDone = { seconds, skipped ->
            vm.coach { it.copy(basics = it.basics + BasicsLog(date, 2, usage.first.id, seconds, skipped)) }
            listenOpen = false
        }, onClose = { listenOpen = false })
    if (reviewOpen) ReviewDialog(state, today, onDone = {
        vm.coach { it.copy(reviewedDays = it.reviewedDays + date) }
        reviewOpen = false
    }) { reviewOpen = false }
}

@Composable
private fun StepRow(number: Int, step: TodayStep, current: Boolean, onClick: () -> Unit) {
    val tone = when (step.kind) {
        StepKind.Words -> Ink.Review
        StepKind.Main -> Ink.Grammar
        StepKind.Writing -> Ink.Reading
        StepKind.Review -> Ink.Mistake
        StepKind.Listen -> Ink.Grammar
    }.color
    Card(onClick = onClick, enabled = !step.complete, modifier = Modifier.fillMaxWidth(),
         colors = CardDefaults.cardColors(containerColor = if (current) tone.copy(alpha = .10f) else MaterialTheme.colorScheme.surface)) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(when { step.skipped -> "–"; step.complete -> "✓"; else -> "$number" }, color = tone,
                 style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.width(32.dp))
            Column(Modifier.weight(1f)) {
                Text(step.title, style = MaterialTheme.typography.titleMedium,
                     color = if (step.complete) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface)
                Text(step.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (!step.skipped && step.target > 1) Text("${step.done}/${step.target}", color = tone, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun DoneCard(s: TodaySummary, openPractice: () -> Unit) {
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Ink.Review.color.copy(alpha = .10f))) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("今日完成", style = MaterialTheme.typography.titleMedium, color = Ink.Review.color)
            Text("今天做了 ${s.answered} 題" + (if (s.sentences > 0) "、中翻英 ${s.sentences} 句" else "") + "。",
                 style = MaterialTheme.typography.bodyMedium)
            if (s.firstTotal > 0) Text("第一次做的 ${s.firstTotal} 題裡，有把握答對 ${s.firstTry} 題" +
                (if (s.fixed > 0) "；錯題重做答對 ${s.fixed} 題" else "") + "。", style = MaterialTheme.typography.bodyMedium)
            Text("能力看的是隔天換句子還答得對，不是今天做了多少。", style = MaterialTheme.typography.bodySmall,
                 color = MaterialTheme.colorScheme.onSurfaceVariant)
            TextButton(onClick = openPractice) { Text("還想多練？到「練習」自由練習 ›") }
        }
    }
}

/** A second look at today's least sure Part 5 question: say why first, then see the explanation. */
@Composable
private fun ReviewDialog(state: AppState, today: LocalDate, onDone: () -> Unit, onClose: () -> Unit) {
    val pick = remember { state.coach.reviewCandidates(today).firstOrNull() }
    val q = remember(pick) { state.available5().flatMap { it.questions }.firstOrNull { it.id == pick?.id } }
    var shown by rememberSaveable { mutableStateOf(false) }
    AlertDialog(onDismissRequest = onClose, title = { Text("回顧沒把握的題目") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (pick == null || q == null) {
                Text("今天還沒有答錯或沒把握的 Part 5 題目。先做主練習，回來再看。")
                return@Column
            }
            Text(pick.skill + " · " + if (pick.correct) "答對但沒把握" else "答錯", color = Ink.Mistake.color)
            Text(q.stem.replace("____", "＿＿＿"), style = MaterialTheme.typography.titleMedium)
            q.options.forEachIndexed { i, o -> Text("(${'A' + i}) ${o.text}") }
            state.answers[q.id]?.let { Text("你第一次選 $it", style = MaterialTheme.typography.bodySmall) }
            if (!shown) {
                Text("先在心裡說出：空格需要什麼？為什麼是這個答案？想好再看解析。", style = MaterialTheme.typography.bodyMedium)
            } else {
                Text("正解 ${q.answer}　${q.options.getOrNull(q.answer.first() - 'A')?.text ?: ""}",
                     color = Ink.Review.color, fontWeight = FontWeight.Bold)
                Text(q.explanationZh)
                q.options.forEachIndexed { i, o ->
                    if ('A' + i != q.answer.first() && o.reasonZh.isNotBlank()) Text("(${'A' + i}) ${o.reasonZh}",
                        style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }, confirmButton = {
        if (pick != null && q != null) {
            if (!shown) TextButton(onClick = { shown = true }) { Text("想好了，看解析") }
            else TextButton(onClick = onDone) { Text("完成回顧") }
        } else TextButton(onClick = onClose) { Text("好") }
    }, dismissButton = { TextButton(onClick = onClose) { Text("稍後") } })
}

@Composable
fun GenerationCard(state: AppState, gen: GenerationActions) {
    val batch = state.batch
    // ask the Mac every 10 seconds while this card is on screen
    LaunchedEffect(Unit) { while (true) { gen.refresh(); kotlinx.coroutines.delay(10_000) } }
    Text("每天 02:00–06:30 自動出題。Mac 空閒時也可以按「開始出題」，按「停止」就停；最多 4 小時、最晚 06:30。" +
         "「停止」不影響今晚的出題；要把 Mac 的記憶體留給別的程式過夜，請按「今晚不出題」，只管這一晚。", style = MaterialTheme.typography.bodyMedium)
    val now = gen.status
    Text(now?.describe() ?: "連不到 Mac，看不到出題狀態", style = MaterialTheme.typography.bodyMedium,
         fontWeight = if (now?.running == true) FontWeight.Bold else null)
    batch?.lastRun?.let { run ->
        val time = runCatching {
            val t = java.time.OffsetDateTime.parse(run.finishedAt ?: run.startedAt)
                .atZoneSameInstant(java.time.ZoneId.systemDefault())
            "%d/%d %02d:%02d".format(t.monthValue, t.dayOfMonth, t.hour, t.minute)
        }.getOrDefault("")
        Text(if (run.finishedAt == null) "出題中…（$time 開始）"
             else "上次出題 $time：短文草稿 ${run.produced} 組、退件 ${run.rejected} 組" +
                  (if (run.relations > 0) "、新增關係字 ${run.relations} 個" else ""),
             style = MaterialTheme.typography.bodySmall)
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = gen.start, enabled = now != null && !now.running && !now.waiting) { Text("開始出題") }
        OutlinedButton(onClick = gen.stop, enabled = now != null && (now.running || now.waiting) && !now.stopping) {
            Text("停止出題")
        }
    }
    val skipped = now?.skipTonight == true
    OutlinedButton(onClick = { gen.skipTonight(!skipped) }, enabled = now != null, modifier = Modifier.fillMaxWidth()) {
        Text(if (skipped) "恢復今晚出題" else "今晚不出題")
    }
}

/** What the generation card can do (#18). */
class GenerationActions(val status: MacBatch?, val start: () -> Unit, val stop: () -> Unit, val refresh: () -> Unit,
                        val skipTonight: (Boolean) -> Unit)

@Composable
private fun ReviewCard(item: ReviewItem, state: AppState, onGrade: (ReviewItem, Boolean) -> Unit) {
    var revealed by rememberSaveable(item.id) { mutableStateOf(false) }
    val word = state.words.firstOrNull { it.id == item.wordId }

    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(if (item.kind == "edge") "搭配／關係" else "字義", style = MaterialTheme.typography.labelMedium,
                 color = MaterialTheme.colorScheme.primary)
            Text(item.cloze.replace("____", "＿＿＿"), style = MaterialTheme.typography.titleLarge)
            Text("先在腦中想出空格的答案，再揭曉。", style = MaterialTheme.typography.bodySmall)

            if (!revealed) {
                Button(onClick = { revealed = true }, modifier = Modifier.fillMaxWidth()) { Text("顯示答案") }
            } else {
                Text(item.answer, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold,
                     color = MaterialTheme.colorScheme.primary)
                if (word != null) {
                    Text("${word.lemma}  ${word.phonetic?.let { "/$it/" } ?: ""}", style = MaterialTheme.typography.titleMedium)
                    word.senses.take(3).forEach { s ->
                        Text("📖 ${s.pos ?: ""} ${s.meanings.joinToString("；")}", style = MaterialTheme.typography.bodyMedium)
                    }
                }
                item.contextSentence?.let {
                    Text("原文：$it", style = MaterialTheme.typography.bodySmall)
                }
                Spacer(Modifier.height(4.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedButton(onClick = { onGrade(item, false) }, modifier = Modifier.weight(1f)) { Text("沒想起來") }
                    Button(onClick = { onGrade(item, true) }, modifier = Modifier.weight(1f)) { Text("想到了") }
                }
                Text("下次複習：想到了 → 間隔拉長；沒想起來 → 明天再來", style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}
