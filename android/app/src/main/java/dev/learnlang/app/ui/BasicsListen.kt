package dev.learnlang.app.ui

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.learnlang.app.data.WritingTask

/**
 * 打基礎 step 2 (#23): listen first, then see the sentence, its Chinese and the point of today's usage, then
 * shadow it. "完成" records the time; "今天跳過" records a skip, so the trial shows where the day stopped.
 */
@Composable
internal fun BasicsListenDialog(vm: AppViewModel, task: WritingTask, onDone: (seconds: Int, skipped: Boolean) -> Unit,
                                onClose: () -> Unit) {
    val sentence = task.answers.first()
    val started = remember { SystemClock.elapsedRealtime() }
    fun seconds() = ((SystemClock.elapsedRealtime() - started) / 1000).toInt()
    var shown by remember { mutableStateOf(false) }
    var shadow by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { vm.speak(sentence) }

    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("聽一句 · ${task.topic}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (!shown) {
                    Text("先只用聽的，想想這句在說什麼。聽不清楚可以再聽。", style = MaterialTheme.typography.bodyMedium)
                } else {
                    Text(sentence, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(task.zh, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.secondaryContainer, RoundedCornerShape(8.dp))
                               .padding(10.dp)) {
                        Text("今天的重點", style = MaterialTheme.typography.labelMedium)
                        Text(task.note, style = MaterialTheme.typography.bodyMedium)
                    }
                    Text("跟著唸一次：可以錄音和原音對照，也可以直接唸。", style = MaterialTheme.typography.bodySmall,
                         color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { vm.speak(sentence) }) { Text("🔊 再聽") }
                    if (!shown) Button(onClick = { shown = true }) { Text("看文字") }
                    else OutlinedButton(onClick = { shadow = true }) { Text("🎙 跟讀錄音") }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onDone(seconds(), false) }, enabled = shown) { Text("跟讀完了") }
        },
        dismissButton = {
            TextButton(onClick = { onDone(seconds(), true) }) { Text("今天跳過") }
        },
    )
    if (shadow) ShadowDialog(vm, sentence) { shadow = false }
}
