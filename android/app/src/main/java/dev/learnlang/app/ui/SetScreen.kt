package dev.learnlang.app.ui

import android.media.MediaPlayer
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.learnlang.app.R
import dev.learnlang.app.data.*

internal val recordings = listOf(R.raw.set_0, R.raw.set_1, R.raw.set_2, R.raw.set_3, R.raw.set_4, R.raw.set_5)

@Composable
fun SetScreen(coach: Coach, vm: AppViewModel, modifier: Modifier, recommended: String?, openWriting: () -> Unit, consumed: () -> Unit,
              zh: Map<String, String> = emptyMap(), openWord: (String) -> Unit = {}) {
    val context = LocalContext.current
    val bank = remember { readSets(context.assets.open("sets.txt").bufferedReader().use { it.readLines() }) }
    val library = bank + coach.exercises.filter { it.part != 2 }
    var selected by rememberSaveable { mutableIntStateOf(-1) }
    LaunchedEffect(recommended) {
        if (recommended != null) {
            selected = coach.suggestSet(library, recommended)?.id ?: -1
            consumed()
        }
    }
    val item = library.firstOrNull { it.id == selected }
    val listScroll = rememberScrollState()
    if (item != null) {
        BackHandler { selected = -1 }
        key(item.id) { Exercise(item, coach, vm, modifier, zh, openWord) { selected = -1 } }
        return
    }
    Column(modifier.fillMaxSize().verticalScroll(listScroll).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("題組練習", style = MaterialTheme.typography.headlineSmall)
        Text("每次一組，離線也能做。離開會保留作答。", style = MaterialTheme.typography.bodyMedium)
        WritingEntry(coach, openWriting)
        library.groupBy { it.part }.forEach { (part, group) ->
            val sets = group.unfinishedFirst(coach.log, coach.drafts)
            Text("Part $part　${sets.first().skill}", style = MaterialTheme.typography.titleMedium)
            sets.forEachIndexed { index, set ->
                val times = set.timesDone(coach.log)
                val tone = when (part) {
                    3 -> Ink.Audio
                    4 -> Ink.Review
                    6 -> Ink.Grammar
                    else -> Ink.Reading
                }
                val draft = coach.drafts[set.id]
                StudyRow((index+1).toString().padStart(2, '0'), tone, set.title, "${set.questions.size} 題 · " +
                    when {
                        draft != null -> "已答 ${draft.count { it != '-' }} 題"
                        times > 0 -> "已練 $times 次"
                        set.source.startsWith("qwen") -> "AI 出題 · 未練習"
                        set.id >= 100 -> "自編 · 已下載"
                        set.audio -> "約 30 秒"
                        else -> "未練習"
                    }, if (draft == null) "開始" else "繼續") { selected = set.id }
            }
        }
    }
}

@Composable
private fun Recording(id: Int, heard: () -> Unit) {
    val context = LocalContext.current
    var player by remember { mutableStateOf<MediaPlayer?>(null) }
    var error by remember { mutableStateOf(false) }
    DisposableEffect(Unit) { onDispose { player?.release() } }
    fun play(rate: Float) {
        player?.release()
        player = null
        error = runCatching {
            val mp = checkNotNull(if (id < recordings.size) MediaPlayer.create(context, recordings[id])
                else MediaPlayer.create(context, android.net.Uri.fromFile(java.io.File(context.filesDir, "exercise-$id.wav"))))
            player = mp
            mp.setOnCompletionListener { heard(); player = null; it.release() }
            mp.playbackParams = mp.playbackParams.setSpeed(rate)
            mp.start()
        }.isFailure
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = { play(1f) }) { Text("播放") }
        TextButton(onClick = { play(.85f) }) { Text("慢速 0.85×") }
        if (player != null) TextButton(onClick = { player?.release(); player = null }) { Text("停止") }
    }
    if (error) Text("播放失敗，請重試。")
}

@Composable
private fun Exercise(item: PracticeSet, coach: Coach, vm: AppViewModel, modifier: Modifier,
                     zh: Map<String, String>, openWord: (String) -> Unit, close: () -> Unit) {
    val reading = item.part in 6..7
    var submitted by rememberSaveable { mutableStateOf<String?>(null) }
    var heard by rememberSaveable { mutableStateOf(!item.audio) }
    val graded = submitted != null
    val picks = submitted ?: coach.drafts[item.id] ?: "-".repeat(item.questions.size)
    var shadow by rememberSaveable { mutableStateOf(false) }
    val scroll = rememberScrollState()
    LaunchedEffect(graded) { if (graded) scroll.scrollTo(0) }
    Column(modifier.fillMaxSize().verticalScroll(scroll).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)) {
        TextButton(onClick = close) { Text("‹ 回題組清單") }
        Text("Part ${item.part}　${item.title}", style = MaterialTheme.typography.titleLarge)
        if (graded) {
            Text("答對 ${item.results(picks).count { it.correct }} / ${picks.length} 題",
                style = MaterialTheme.typography.headlineSmall, color = Ink.Review.color)
        }
        if (item.audio) {
            if (!shadow) Recording(item.id) { heard = true }
            if (graded) OutlinedButton(onClick = { shadow = true }) { Text("逐句精聽與跟讀") }
            if (shadow) ShadowDialog(vm, item.passage) { shadow = false }
            if (!heard) Text("可先看問題，聽完整段後交卷。")
        }
        if (graded && reading) {
            ZhPending(item.zhTexts(), zh)
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    item.gradedLines().forEach { line ->
                        if (line.isBlank()) HorizontalDivider()
                        else Column {
                            TappableText(line, openWord, toeicMarks = true)
                            ZhLine(zh.zhFor(lineForZh(line)))
                        }
                    }
                    Text("點英文單字可以打開詞卡", style = MaterialTheme.typography.labelSmall,
                         color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        } else if (!item.audio || graded) {
            var body = item.passage
            if (item.part == 6) item.questions.forEachIndexed { i, q ->
                val word = when {
                    graded -> q.choices[q.key-'A']
                    picks[i] == '-' -> "＿＿＿"
                    else -> q.choices[picks[i]-'A']
                }
                body = body.replace(q.text, "${q.text} $word")
            }
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (item.audio) Text("逐字稿", color = Ink.Audio.color)
                    body.lines().forEachIndexed { i, line ->
                        if (line.isBlank()) HorizontalDivider()
                        else Text(if (item.part == 3) "${if (i%2==0) "A" else "B"}  $line" else line,
                                  style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
        }
        item.questions.forEachIndexed { i, q ->
            if (graded && item.part == 7) Column {
                Row {
                    Text("${i+1}. ", fontWeight = FontWeight.Bold)
                    TappableText(q.text, openWord, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Bold)
                }
                ZhLine(zh.zhFor(q.text))
            } else Text(if (item.part==6) "第 ${i+1} 空" else "${i+1}. ${q.text}", fontWeight = FontWeight.Bold)
            q.choices.forEachIndexed { j, text ->
                val letter = 'A'+j
                val mine = picks[i] == letter
                val correct = graded && letter == q.key
                val tone = when {
                    correct -> Ink.Review.color
                    graded && mine -> Ink.Mistake.color
                    mine -> Ink.Grammar.color
                    else -> MaterialTheme.colorScheme.onSurface
                }
                val label = when {
                    correct && mine -> "✓ 答對"
                    correct -> "✓ 正解"
                    graded && mine -> "✗ 你選"
                    mine -> "●"
                    else -> ""
                }
                val bg = if (correct || mine) tone.copy(alpha = .12f) else MaterialTheme.colorScheme.surface
                if (graded && reading) Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = bg)) {
                    Column(Modifier.padding(12.dp)) {
                        Row {
                            Text("$letter.  ", color = tone)
                            TappableText(text, openWord, Modifier.weight(1f, fill = false),
                                         style = MaterialTheme.typography.bodyLarge, color = tone)
                            Text(label, color = tone)
                        }
                        ZhLine(zh.zhFor(text), small = true)
                    }
                } else Card(onClick = {
                    vm.coach { c ->
                        val previous = c.drafts[item.id] ?: "-".repeat(item.questions.size)
                        c.copy(drafts = c.drafts + (item.id to previous.replaceRange(i,i+1,letter.toString())))
                    }
                }, enabled = !graded, modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = bg, disabledContainerColor = bg)) {
                    Text("$letter.  $text  $label", color = tone, modifier = Modifier.padding(12.dp))
                }
            }
            if (graded) Text(q.note, style = MaterialTheme.typography.bodyMedium)
            HorizontalDivider()
        }
        if (graded) Button(onClick = close) { Text("完成") }
        else Button(enabled = heard && '-' !in picks, onClick = {
            submitted = picks
            vm.coach { it.submitSet(item, picks) }
        }, modifier = Modifier.fillMaxWidth()) { Text("交卷 · 已答 ${picks.count { it != '-' }}/${picks.length}") }
    }
}


/** A Chinese note under English on a Part 6/7 answer page (#25). Nothing while it is still being made, or for an
 *  option without a meaning ("$240"); a passage line the Mac could not translate says so. */
@Composable
internal fun ZhLine(note: String?, small: Boolean = false) {
    if (note == null) return
    if (note.isBlank()) {
        if (!small) Text("🤖 這段沒有翻譯成功", style = MaterialTheme.typography.labelSmall,
                         color = MaterialTheme.colorScheme.onSurfaceVariant)
        return
    }
    Text(note, style = if (small) MaterialTheme.typography.bodySmall else MaterialTheme.typography.bodyMedium,
         color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** One line for the whole page when some Chinese has not been made on the Mac yet. */
@Composable
internal fun ZhPending(texts: List<String>, zh: Map<String, String>) {
    if (texts.any { zh.zhFor(it) == null })
        Text("🤖 部分中文翻譯準備中：Mac 夜間翻好後，同步就會出現", style = MaterialTheme.typography.labelSmall,
             color = MaterialTheme.colorScheme.onSurfaceVariant)
}
