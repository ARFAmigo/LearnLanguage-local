package dev.learnlang.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.learnlang.app.data.AppState
import dev.learnlang.app.data.Part5Session
import dev.learnlang.app.data.Question
import kotlinx.coroutines.delay

private val Right: Color @Composable get() = Ink.Review.color
private val Miss: Color @Composable get() = Ink.Mistake.color

class Part5Actions(
    val lessonResults: Map<String,List<Boolean>>,
    val recordLesson: (String, Int, Boolean) -> Unit,
    val unsure: (Int) -> Unit,
    val report: (Int, String) -> Unit,
    val excluded: Set<Int>,
    val choose: (questionId: Int, letter: String, elapsedSec: Int) -> Unit,
    val goto: (index: Int, elapsedSec: Int) -> Unit,
    val submit: (elapsedSec: Int) -> Unit,
    val save: (elapsedSec: Int) -> Unit,   // keep the time when the screen goes away (stays open)
    val leave: (elapsedSec: Int) -> Unit,  // back to Today; the set stays saved
    val close: (again: Boolean) -> Unit,
    val openWord: (String) -> Unit = {},   // tap an English word on the answer page (#11)
)

/** A Part 5 set: answer freely (change answers, move back and forth), then hand in to see the score and explanations. */
@Composable
fun Part5Screen(state: AppState, modifier: Modifier, actions: Part5Actions) {
    val session = state.part5Session ?: return
    val byId = state.part5Items.flatMap { it.questions }.associateBy { it.id }
    val questions = session.questionIds.filterNot { it in actions.excluded }.mapNotNull { byId[it] }
    val kinds = state.part5Items.flatMap { p -> p.questions.map { it.id to (p.title ?: "") } }.toMap()
    if (questions.isEmpty()) {
        Column(modifier.padding(24.dp)) {
            Text("這組題目已經不在手機上了。")
            Button(onClick = { actions.close(false) }) { Text("關閉") }
        }
        return
    }
    if (session.submittedAt != null) {
        Part5Result(session, questions, kinds, state.answers, modifier, actions)
    } else {
        Part5Answering(session, questions, kinds, modifier, actions)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Part5Answering(session: Part5Session, questions: List<Question>, kinds: Map<Int, String>,
                           modifier: Modifier, actions: Part5Actions) {
    // Time counts only while this screen is open (in memory; saved on every action and when leaving).
    var elapsed by remember(session.startedAt) { mutableIntStateOf(session.elapsedSec) }
    LaunchedEffect(session.startedAt) {
        while (true) { delay(1000); elapsed++ }
    }
    val latest = remember { mutableIntStateOf(0) }
    latest.intValue = elapsed
    DisposableEffect(session.startedAt) { onDispose { actions.save(latest.intValue) } }

    var confirm by remember { mutableStateOf(false) }
    val index = session.current.coerceIn(0, questions.lastIndex)
    val q = questions[index]
    val chosen = session.draft[q.id]
    val done = questions.count { it.id in session.draft }

    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
           verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Part 5・第 ${index + 1} / ${questions.size} 題", style = MaterialTheme.typography.titleMedium,
                 modifier = Modifier.weight(1f))
            Text("⏱ ${clock(elapsed)}", style = MaterialTheme.typography.bodyMedium,
                 color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        LinearProgressIndicator(progress = { done / questions.size.toFloat() }, modifier = Modifier.fillMaxWidth())

        // question number strip: filled = answered, ring = current
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            questions.forEachIndexed { i, item ->
                val answered = item.id in session.draft
                Box(
                    Modifier.size(34.dp)
                        .background(if (answered) MaterialTheme.colorScheme.primaryContainer else Color.Transparent, CircleShape)
                        .then(if (i == index) Modifier.border(2.dp, MaterialTheme.colorScheme.primary, CircleShape)
                              else Modifier)
                        .clickable { actions.goto(i, elapsed) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text("${i + 1}", fontWeight = if (i == index) FontWeight.Bold else FontWeight.Normal,
                         color = if (i == index) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                         fontSize = if (i == index) 16.sp else 14.sp)
                }
            }
        }

        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                TextButton(onClick = { actions.unsure(q.id) }) {
                    Text(if (q.id in session.unsure) "★ 沒把握，交卷後加強" else "☆ 沒把握")
                }

                Text(q.stem.replace("____", "＿＿＿"), style = MaterialTheme.typography.titleMedium)
                q.options.forEachIndexed { i, opt ->
                    val letter = ('A' + i).toString()
                    val selected = letter == chosen
                    OutlinedCard(
                        modifier = Modifier.fillMaxWidth().clickable { actions.choose(q.id, letter, elapsed) },
                        border = BorderStroke(if (selected) 2.dp else 1.dp,
                                              if (selected) MaterialTheme.colorScheme.primary
                                              else MaterialTheme.colorScheme.outlineVariant),
                    ) {
                        Row(Modifier.padding(12.dp)) {
                            Text("($letter) ", fontWeight = FontWeight.Bold)
                            Text(opt.text)
                        }
                    }
                }
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton(onClick = { actions.goto(index - 1, elapsed) }, enabled = index > 0,
                           modifier = Modifier.weight(1f)) { Text("上一題") }
            if (index < questions.lastIndex) {
                Button(onClick = { actions.goto(index + 1, elapsed) }, modifier = Modifier.weight(1f)) { Text("下一題") }
            } else {
                Button(onClick = { confirm = true }, modifier = Modifier.weight(1f)) { Text("交卷") }
            }
        }
        if (index < questions.lastIndex) {
            TextButton(onClick = { confirm = true }, modifier = Modifier.align(Alignment.End)) { Text("交卷（已答 $done / ${questions.size}）") }
        }
        Text("答案交卷後才會公布，交卷前都可以改。離開也沒關係，下次會從這裡繼續。",
             style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        TextButton(onClick = { actions.leave(elapsed) }) { Text("先離開，等等再做") }
    }

    if (confirm) {
        val left = questions.size - done
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text("交卷？") },
            text = { Text(if (left == 0) "${questions.size} 題都答完了。" else "還有 $left 題沒作答。沒作答的題目不計分，之後會再出現。") },
            confirmButton = { TextButton(onClick = { confirm = false; actions.submit(elapsed) }) { Text("交卷") } },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("繼續作答") } },
        )
    }
}

@Composable
private fun Part5Result(session: Part5Session, questions: List<Question>, kinds: Map<Int, String>,
                        answers: Map<Int, String>, modifier: Modifier, actions: Part5Actions) {
    val answered = questions.filter { it.id in session.draft }
    val right = answered.count { session.draft[it.id] == it.answer }
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
           verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("成績", style = MaterialTheme.typography.labelLarge)
                Row(verticalAlignment = Alignment.Bottom) {
                    Text("$right", fontSize = 40.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                    Text("  / ${answered.size} 題答對", style = MaterialTheme.typography.titleMedium,
                         modifier = Modifier.padding(bottom = 8.dp))
                }
                val skipped = questions.size - answered.size
                if (skipped > 0) Text("$skipped 題沒作答，之後會再出現", style = MaterialTheme.typography.bodySmall)
                val per = if (answered.isNotEmpty()) session.elapsedSec / answered.size else 0
                Text("用時 ${clock(session.elapsedSec)}（平均每題 $per 秒；正式考試大約每題 20–30 秒）",
                     style = MaterialTheme.typography.bodySmall)
                val byKind = questions.groupBy { kinds[it.id].orEmpty() }.filterKeys { it.isNotBlank() }
                if (byKind.size > 1) {
                    Text(byKind.entries.joinToString("・") { (k, qs) ->
                        "$k ${qs.count { session.draft[it.id] == it.answer }}/${qs.size}" },
                        style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton(onClick = { actions.close(false) }, modifier = Modifier.weight(1f)) { Text("完成") }
            Button(onClick = { actions.close(true) }, modifier = Modifier.weight(1f)) { Text("再做一組") }
        }

        Text("詳解", style = MaterialTheme.typography.titleMedium)
        questions.forEachIndexed { i, q ->
            ResultCard(i + 1, q, session.draft[q.id], kinds[q.id], actions)
            var flag by remember(q.id) { mutableStateOf(false) }
            TextButton(onClick = { flag = true }) { Text("回報第 ${i+1} 題並停用") }
            if (flag) AlertDialog(onDismissRequest = { flag = false }, title = { Text("哪裡有問題？") },
                text = { Column {
                    listOf("答案錯誤", "可能雙解", "英文不自然", "解析不符", "其他").forEach { reason ->
                        TextButton(onClick = { flag = false; actions.report(q.id, reason) }) { Text(reason) }
                    }
                } }, confirmButton = { TextButton(onClick = { flag = false }) { Text("取消") } })
        }

        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton(onClick = { actions.close(false) }, modifier = Modifier.weight(1f)) { Text("完成") }
            Button(onClick = { actions.close(true) }, modifier = Modifier.weight(1f)) { Text("再做一組") }
        }
        Spacer(Modifier.size(8.dp))
    }
}

@Composable
private fun ResultCard(n: Int, q: Question, chosen: String?, kind: String?, actions: Part5Actions) {
    val ok = chosen == q.answer
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("$n. ", fontWeight = FontWeight.Bold)
                Text(when { chosen == null -> "沒作答"; ok -> "✓ 答對"; else -> "✗ 答錯" },
                     color = when { chosen == null -> MaterialTheme.colorScheme.onSurfaceVariant; ok -> Right; else -> Miss },
                     fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                kind?.takeIf { it.isNotBlank() }?.let {
                    Text(it, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                }
            }
            TappableText(q.stem.replace("____", "＿＿＿"), actions.openWord, toeicMarks = true)
            when {
                q.stemZh == null -> Text("🤖 中文翻譯準備中：Mac 夜間翻好後，同步就會出現",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                q.stemZh.isNotBlank() -> Text("🤖 ${q.stemZh}", style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            var all by remember(q.id) { mutableStateOf(false) }
            q.options.forEachIndexed { i, opt ->
                val letter = ('A' + i).toString()
                val isAnswer = letter == q.answer
                val mine = letter == chosen
                if (all || mine || isAnswer) Column {
                    Row {
                        Text("($letter) ", fontWeight = FontWeight.Bold,
                             color = when { isAnswer -> Right; mine -> Miss; else -> Color.Unspecified })
                        TappableText(opt.text, actions.openWord, style = MaterialTheme.typography.bodyMedium,
                             color = when { isAnswer -> Right; mine -> Miss; else -> Color.Unspecified },
                             fontWeight = if (isAnswer || mine) FontWeight.Bold else FontWeight.Normal,
                             toeicMarks = true)
                        if (isAnswer) Text("  ✓ 正解", color = Right, style = MaterialTheme.typography.labelMedium)
                        if (mine && !isAnswer) Text("  你的答案", color = Miss, style = MaterialTheme.typography.labelMedium)
                    }
                    q.meanings.getOrNull(i)?.let {
                        Text("📖 $it", style = MaterialTheme.typography.bodySmall,
                             color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 28.dp))
                    }
                    if (!isAnswer && opt.reasonZh.isNotBlank()) {
                        Text(opt.reasonZh, style = MaterialTheme.typography.bodySmall,
                             color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 28.dp))
                    }
                }
            }
            TextButton(onClick = { all = !all }) { Text(if (all) "收合其他選項" else "查看全部選項與原因") }
            Text("點英文單字可以看詞卡和關係字　$TOEIC_LEGEND", style = MaterialTheme.typography.labelSmall,
                 color = MaterialTheme.colorScheme.onSurfaceVariant)
            Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.secondaryContainer, RoundedCornerShape(8.dp))
                       .padding(12.dp)) {
                Text("解析", style = MaterialTheme.typography.labelMedium)
                Text(q.explanationZh, style = MaterialTheme.typography.bodyMedium)
            }
            lessons.find { it.title == kind }?.let { unit ->
                var show by remember(q.id) { mutableStateOf(false) }
                TextButton(onClick = { show = !show }) { Text(if (show) "收合短課" else "讀懂${unit.title} ›") }
                if (show) MiniLesson(unit, actions.lessonResults[unit.title].orEmpty().size, actions.recordLesson)
            }
        }
    }
}

private fun clock(sec: Int) = "%d:%02d".format(sec / 60, sec % 60)
