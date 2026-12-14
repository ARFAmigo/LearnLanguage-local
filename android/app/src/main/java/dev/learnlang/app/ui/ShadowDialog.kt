package dev.learnlang.app.ui

import android.Manifest
import android.content.pm.PackageManager
import android.media.MediaPlayer
import android.media.MediaRecorder
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import dev.learnlang.app.LearnApp
import java.io.File
import kotlinx.coroutines.delay

internal fun phrases(text: String) = text.lines().flatMap { line ->
    line.split(Regex("(?<=[.!?])\\s+(?=[A-Z])"))
}.map { it.trim() }.filter { it.isNotEmpty() }.fold(mutableListOf<String>()) { acc, phrase ->
    if (acc.lastOrNull()?.substringAfterLast(' ') in listOf("Mr.","Ms.","Mrs.","Dr.")) {
        acc[acc.lastIndex] += " $phrase"
    } else acc.add(phrase)
    acc
}

@Suppress("DEPRECATION")
@Composable
internal fun ShadowDialog(vm: AppViewModel, text: String, close: () -> Unit) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val speaker = (context.applicationContext as LearnApp).speaker
    val sentences = remember(text) { phrases(text) }
    if (sentences.isEmpty()) return
    var index by remember { mutableIntStateOf(0) }
    val phrase = sentences[index]
    val state by vm.state.collectAsState()
    val saved = phrase in state.coach.listenLater
    val clip = remember { File(context.cacheDir, "shadow.m4a") }
    var player by remember { mutableStateOf<MediaPlayer?>(null) }
    var recorder by remember { mutableStateOf<MediaRecorder?>(null) }
    var recorded by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var hidden by remember { mutableStateOf(false) }
    fun quiet() {
        player?.release()
        player = null
        speaker.stop()
    }
    fun finish() {
        val mic = recorder ?: return
        recorder = null
        recorded = runCatching { mic.stop() }.isSuccess
        mic.release()
        if (!recorded) error = "錄音太短或麥克風忙碌，請再試一次。"
    }
    fun clear() {
        quiet()
        finish()
        clip.delete()
        recorded = false
        error = ""
    }
    DisposableEffect(lifecycle) {
        clip.delete()
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) { quiet(); finish() }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer); clear() }
    }
    LaunchedEffect(recorder) {
        if (recorder != null) { delay(20000); finish() }
    }
    fun start() {
        clear()
        var mic: MediaRecorder? = null
        runCatching {
            val capture = MediaRecorder()
            mic = capture
            capture.setAudioSource(MediaRecorder.AudioSource.MIC)
            capture.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            capture.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            capture.setOutputFile(clip.absolutePath)
            capture.prepare()
            capture.start()
            recorder = capture
        }.onFailure {
            mic?.release()
            error = "無法使用麥克風，仍可聆聽與跟讀。"
        }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        error = if (it) "已允許麥克風，按「錄音」開始。" else "未開放麥克風，可以直接跟讀。"
    }
    fun listen(n: Int) {
        quiet()
        error = if (speaker.listen(phrase,n)) "" else "請先安裝手機的離線英文語音。"
    }
    AlertDialog(onDismissRequest=close, title = { Text("精聽跟讀　${index+1}/${sentences.size}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(if (hidden) "先聽一句，試著說出來。" else phrase, style=MaterialTheme.typography.bodyLarge)
                Row {
                    TextButton(onClick={ hidden = !hidden }) { Text(if(hidden) "顯示文字" else "隱藏文字") }
                    TextButton(onClick={ vm.coach { it.copy(listenLater = if (phrase in it.listenLater)
                        it.listenLater-phrase else it.listenLater+phrase) } }) { Text(if(saved) "已收藏 ✓" else "收藏重聽") }
                }
                Row {
                    Button(enabled=recorder==null,onClick={ listen(1) }) { Text("聽一句") }
                    TextButton(enabled=recorder==null,onClick={ listen(3) }) { Text("連播 3 次") }
                    TextButton(enabled=recorder==null,onClick={ quiet() }) { Text("停止") }
                }
                Text("單句使用手機離線英文語音，音色可能與原題不同。",style=MaterialTheme.typography.bodySmall)
                HorizontalDivider()
                Row {
                    OutlinedButton(onClick={
                        when {
                            recorder != null -> finish()
                            context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED -> start()
                            else -> permission.launch(Manifest.permission.RECORD_AUDIO)
                        }
                    }) { Text(if(recorder!=null) "停止錄音" else "錄音") }
                    TextButton(enabled=recorded && recorder==null, onClick={
                        quiet()
                        runCatching {
                            val mp = checkNotNull(MediaPlayer.create(context, android.net.Uri.fromFile(clip)))
                            player = mp
                            mp.start()
                        }.onFailure { error = "播放失敗，請重新錄音。" }
                    }) { Text("聽自己的聲音") }
                }
                Text("最長 20 秒。錄音不會上傳，換句或關閉就會刪除。",style=MaterialTheme.typography.bodySmall)
                if(error.isNotEmpty()) Text(error, style=MaterialTheme.typography.bodyMedium)
                Row {
                    TextButton(enabled=index>0,onClick={ clear(); index-- }) { Text("上一句") }
                    TextButton(enabled=index<sentences.lastIndex,onClick={ clear(); index++ }) { Text("下一句") }
                }
            }
        }, confirmButton={ TextButton(onClick=close) { Text("完成") } })
}
