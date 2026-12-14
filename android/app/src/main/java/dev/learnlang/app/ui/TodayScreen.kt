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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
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
fun TodayScreen(state: AppState, modifier: Modifier, vm: AppViewModel,
                openWriting: () -> Unit, openSkill: (String) -> Unit, openPlan: () -> Unit, onGrade: (ReviewItem, Boolean) -> Unit,
                onOpenReading: () -> Unit, onOpenPlacement: () -> Unit, onOpenPart5: () -> Unit) {
    val today = LocalDate.now().toString()
    val known = state.words.filter { it.status == "known" }.map { it.id }.toSet()
    val due = state.reviewItems.filter { it.dueAt <= today && state.reviewedOn[it.id] != today && it.wordId !in known }
    val doneToday = state.reviewedOn.count { it.value == today }
    val unread = Repository.unfinishedPacks(state)
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
        CoachCard(state, vm, onOpenPart5, openPlan, openSkill, openWriting)
        Text("複習與閱讀", style = MaterialTheme.typography.titleMedium)
        var expanded by rememberSaveable { mutableStateOf(false) }
        StudyRow("字", Ink.Review, "單字複習", if (due.isEmpty()) "今天已完成 $doneToday 題" else "待複習 ${due.size} 題",
            if (due.isEmpty()) "已完成" else if (expanded) "收合" else "展開", due.isNotEmpty()) { expanded = !expanded }
        if (expanded) due.firstOrNull()?.let { ReviewCard(it, state, onGrade) }
        StudyRow("文", Ink.Reading, "短文閱讀", "還有 $unread 篇未完成", "選文章", state.packs.isNotEmpty(), onOpenReading)
        if (state.coach.listenLater.isNotEmpty()) {
            var open by rememberSaveable { mutableStateOf(false) }
            StudyRow("聽", Ink.Audio, "精聽收藏", "${state.coach.listenLater.size} 句待複習", "重聽") { open = true }
            if (open) {
                val saved = remember { state.coach.listenLater.joinToString("\n") }
                ShadowDialog(vm, saved) { open = false }
            }
        }
        GrammarLibrary(state, vm)
        if (state.level == null) OutlinedButton(onClick = onOpenPlacement) { Text("英文分級測驗 · 約 3 分鐘") }
    }
}

@Composable
fun GenerationCard(state: AppState, onRequestPacks: () -> Unit) {
    val batch = state.batch
    val pending = (batch?.pendingJobs ?: 0) > 0
    Text(if (pending) "已排程，草稿經過審核後才能同步。"
         else "每天 02:00–06:30 產生草稿，通過審核後才會下載。", style = MaterialTheme.typography.bodyMedium)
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
