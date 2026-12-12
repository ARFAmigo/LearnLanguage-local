package dev.learnlang.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.learnlang.app.data.AppState
import dev.learnlang.app.data.Repository
import dev.learnlang.app.data.ReviewItem
import java.time.LocalDate

@Composable
fun TodayScreen(state: AppState, modifier: Modifier, onGrade: (ReviewItem, Boolean) -> Unit, onOpenReading: () -> Unit,
                onRequestPacks: () -> Unit, onOpenPlacement: () -> Unit, onOpenPart5: () -> Unit) {
    val today = LocalDate.now().toString()
    val known = state.words.filter { it.status == "known" }.map { it.id }.toSet()
    val due = state.reviewItems.filter { it.dueAt <= today && state.reviewedOn[it.id] != today && it.wordId !in known }
    val doneToday = state.reviewedOn.count { it.value == today }
    val unreadPacks = state.packs.count { p -> p.questions.any { it.id !in state.answers } }

    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
           verticalArrangement = Arrangement.spacedBy(16.dp)) {
        if (state.level == null) {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("先做分級測驗", style = MaterialTheme.typography.titleMedium)
                    Text("20 題、大約 3 分鐘。知道你的級別後，出題會挑適合你的單字和難度。",
                         style = MaterialTheme.typography.bodyMedium)
                    Button(onClick = onOpenPlacement) { Text("開始測驗") }
                }
            }
        }
        Text("今日複習", style = MaterialTheme.typography.headlineSmall)
        Text("待複習 ${due.size} 題・今天已完成 $doneToday 題", style = MaterialTheme.typography.bodyMedium)

        val item = due.firstOrNull()
        if (item == null) {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    Text(if (state.reviewItems.isEmpty()) "還沒有複習項目。先讀一篇短文、作答後就會出現。"
                         else "今天的複習都完成了 🎉", style = MaterialTheme.typography.bodyLarge)
                }
            }
        } else {
            ReviewCard(item, state, onGrade)
        }

        HorizontalDivider()
        Part5Card(state, onOpenPart5)

        HorizontalDivider()
        Text("閱讀", style = MaterialTheme.typography.titleMedium)
        Text(if (unreadPacks > 0) "還有 $unreadPacks 篇短文沒做完" else "題包都做完了，同步後會有新的",
             style = MaterialTheme.typography.bodyMedium)
        Button(onClick = onOpenReading, enabled = state.packs.isNotEmpty()) { Text("讀一篇") }

        HorizontalDivider()
        GenerationCard(state, onRequestPacks)
    }
}

@Composable
private fun Part5Card(state: AppState, onOpen: () -> Unit) {
    val session = state.part5Session?.takeIf { it.submittedAt == null }
    val onPhone = Repository.unansweredPart5(state)
    Text("Part 5 單句填空", style = MaterialTheme.typography.titleMedium)
    when {
        session != null -> {
            Text("上次的 ${session.questionIds.size} 題還沒交卷（已答 ${session.draft.size} 題）",
                 style = MaterialTheme.typography.bodyMedium)
            Button(onClick = onOpen) { Text("繼續作答") }
        }
        onPhone > 0 -> {
            val n = minOf(state.part5Size, onPhone)
            Text("一次 $n 題，全部做完再交卷看詳解。手機上還有 $onPhone 題。" +
                 (if (onPhone < state.part5Size) "（不足 ${state.part5Size} 題，同步後會補）" else ""),
                 style = MaterialTheme.typography.bodyMedium)
            Button(onClick = onOpen) { Text("開始練習（$n 題）") }
        }
        else -> Text("還沒有 Part 5 題目。Mac 每晚 02:00 起會出題，早上同步後就有。",
                     style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun GenerationCard(state: AppState, onRequestPacks: () -> Unit) {
    val batch = state.batch
    val pending = (batch?.pendingJobs ?: 0) > 0
    Text("出題", style = MaterialTheme.typography.titleMedium)
    Text(
        if (pending) "已排程。Mac 有空時就會開始（最晚凌晨 2 點），明早同步後就有新題目。"
        else "Mac 每晚 02:00 起會自動補題到上限（在「題庫」頁設定）。想睡前就先開始，可以按下面的按鈕。",
        style = MaterialTheme.typography.bodyMedium,
    )
    batch?.lastRun?.let { run ->
        val time = runCatching {
            val t = java.time.OffsetDateTime.parse(run.finishedAt ?: run.startedAt)
                .atZoneSameInstant(java.time.ZoneId.systemDefault())
            "%d/%d %02d:%02d".format(t.monthValue, t.dayOfMonth, t.hour, t.minute)
        }.getOrDefault("")
        Text(if (run.finishedAt == null) "出題中…（$time 開始）"
             else "上次出題 $time：新增 ${run.produced} 組、退件 ${run.rejected} 組" +
                  (if (run.relations > 0) "、新增關係字 ${run.relations} 個" else ""),
             style = MaterialTheme.typography.bodySmall)
    }
    OutlinedButton(onClick = onRequestPacks, enabled = !pending) { Text(if (pending) "已排程" else "今晚出題") }
}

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
