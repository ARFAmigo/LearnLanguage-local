package dev.learnlang.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import dev.learnlang.app.data.Levels
import dev.learnlang.app.data.audioOrder
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel

private enum class Tab(val label: String, val icon: ImageVector) {
    Today("今日", Icons.Filled.Home),
    Sets("題組", Icons.Filled.PlayArrow),
    Read("閱讀", Icons.Filled.Email),
    Words("詞卡", Icons.Filled.Star),
    Stock("題庫", Icons.AutoMirrored.Filled.List),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun App(vm: AppViewModel = viewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    val sync by vm.sync.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableStateOf(Tab.Today) }
    var stockAudio by rememberSaveable { mutableStateOf(intArrayOf()) }
    var recommended by rememberSaveable { mutableStateOf<String?>(null) }
    var writing by rememberSaveable { mutableStateOf(false) }
    var planning by rememberSaveable { mutableStateOf(false) }
    var openPackId by rememberSaveable { mutableStateOf<Int?>(null) }
    var showSettings by remember { mutableStateOf(false) }
    val notice by vm.notice.collectAsStateWithLifecycle()
    val placement by vm.placement.collectAsStateWithLifecycle()
    val part5Open by vm.part5Open.collectAsStateWithLifecycle()
    val mockOpen by vm.mockOpen.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(notice) {
        notice?.let { snackbar.showSnackbar(it); vm.clearNotice() }
    }

    StudyTheme {
        Scaffold(
            snackbarHost = { SnackbarHost(snackbar) },
            topBar = {
                TopAppBar(
                    title = {
                        Column {
                            Text(if (writing) "中翻英" else if (part5Open) "單句填空" else if (planning) "學習規劃" else if (tab == Tab.Today) "今日學習" else if (tab == Tab.Stock) "題庫" else "LearnLanguage",
                                 style = MaterialTheme.typography.titleLarge)
                            Text(syncLabel(sync, state.pendingAttempts.size + state.pendingLookups.size + state.coach.writing.count { !it.synced }, state.lastSyncAt),
                                 style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                        }
                    },
                    actions = {
                        if (sync == SyncStatus.Running) {
                            CircularProgressIndicator(Modifier.padding(12.dp), strokeWidth = 2.dp)
                        } else {
                            IconButton(onClick = vm::sync) { Icon(Icons.Filled.Refresh, "同步") }
                        }
                        IconButton(onClick = { showSettings = true }) { Icon(Icons.Filled.Settings, "設定") }
                    },
                )
            },
            bottomBar = {
                if (!mockOpen) NavigationBar {
                    Tab.entries.forEach { t ->
                        NavigationBarItem(
                            selected = tab == t && !part5Open,
                            onClick = { writing = false; recommended = null; planning = false; tab = t; if (t != Tab.Read) openPackId = null; if (part5Open) vm.leavePart5(-1) },
                            icon = { Icon(t.icon, t.label) },
                            label = { Text(t.label) },
                        )
                    }
                }
            },
        ) { padding ->
            val modifier = Modifier.padding(padding)
            val p = placement
            if (mockOpen) {
                MockScreen(state, vm, modifier)
            } else if (p != null) {
                PlacementScreen(p, modifier, onRetry = vm::openPlacement, onClose = vm::closePlacement,
                                onFinish = vm::finishPlacement)
            } else if (part5Open && state.part5Session != null) {
                Part5Screen(state, modifier, Part5Actions(
                    lessonResults = state.coach.lessonResults, recordLesson = vm::recordLesson,
                    unsure = vm::unsure, report = vm::report, excluded = state.coach.blocked + state.coach.reports.keys,
                    choose = vm::choosePart5, goto = vm::gotoPart5, submit = vm::submitPart5,
                    save = vm::savePart5Time, leave = vm::leavePart5, close = vm::closePart5,
                ))
            } else if (writing) {
                WritingScreen(state, vm, modifier) { writing = false }
            } else if (planning) {
                PlanScreen(state.coach, vm, modifier, close = { planning = false },
                    sets = { planning = false; tab = Tab.Sets })
            } else when (tab) {
                Tab.Today -> TodayScreen(state, modifier, vm, openWriting = { writing = true }, openSkill = { recommended = it; tab = Tab.Sets }, openPlan = { planning = true }, onGrade = vm::grade,
                                         onOpenReading = { tab = Tab.Read },
                                         onOpenPlacement = vm::openPlacement, onOpenPart5 = vm::openPart5)
                Tab.Sets -> SetScreen(state.coach, vm, modifier, recommended, { writing = true }) { recommended = null }
                Tab.Read -> {
                    val pack = state.packs.firstOrNull { it.id == openPackId }
                    if (pack == null) {
                        PackListScreen(state, modifier, onOpen = { openPackId = it })
                    } else {
                        PackScreen(pack, state, modifier, onBack = { openPackId = null },
                                   onAnswer = vm::answer, onLookup = vm::lookup)
                    }
                }
                Tab.Words -> WordsScreen(state, modifier, WordActions(
                    speak = vm::speak, setStatus = vm::setWordStatus, addWord = { vm.addWord(it) },
                    lookup = vm::lookupDict, suggest = vm::suggest,
                ))
                Tab.Stock -> StockScreen(state, modifier, vm::requestPacks, onSetCap = vm::setStockCap, onSetPart5Cap = vm::setPart5Cap) { shelf ->
                    when (shelf.part) {
                        2 -> {
                            val pool = state.coach.exercises.filter { it.part == 2 }.map { it.id } + tracks.indices
                            stockAudio = state.coach.audioOrder(pool).take(3).toIntArray()
                        }
                        5 -> vm.openPart5()
                        8 -> tab = Tab.Read
                        else -> { recommended = shelf.title; tab = Tab.Sets }
                    }
                }
            }
        }

        if (stockAudio.isNotEmpty()) Listening(vm, state.coach.exercises.filter { it.part == 2 },
            stockAudio.toList()) { stockAudio = intArrayOf() }

        if (showSettings) {
            SettingsDialog(state.serverUrl, state.token, state.syncIntervalHours, state.level?.level, state.part5Size,
                           onPart5Size = vm::setPart5Size,
                           onDismiss = { showSettings = false },
                           onSave = { url, token, hours -> vm.saveSettings(url, token, hours); showSettings = false },
                           onLevel = vm::setLevelManually,
                           onRetest = { showSettings = false; vm.openPlacement() })
        }
    }
}

private fun syncLabel(sync: SyncStatus, pending: Int, lastSyncAt: String?): String {
    val queued = if (pending > 0) "・$pending 筆待上傳" else ""
    val last = lastSyncAt?.let {
        runCatching {
            val t = java.time.OffsetDateTime.parse(it)
            val day = if (t.toLocalDate() == java.time.LocalDate.now()) "" else "${t.monthValue}/${t.dayOfMonth} "
            "上次同步 $day%02d:%02d".format(t.hour, t.minute)
        }.getOrNull()
    } ?: "尚未同步"
    return when (sync) {
        SyncStatus.Running -> "同步中…"
        is SyncStatus.Failed -> (if (sync.message.startsWith("連不到")) "離線使用中" else sync.message) + queued
        else -> last + queued
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SettingsDialog(url: String, token: String, syncHours: Int, level: String?, part5Size: Int,
                           onPart5Size: (Int) -> Unit, onDismiss: () -> Unit,
                           onSave: (String, String, Int) -> Unit, onLevel: (String) -> Unit, onRetest: () -> Unit) {
    var u by remember { mutableStateOf(url) }
    var t by remember { mutableStateOf(token) }
    var h by remember { mutableStateOf(syncHours) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("設定") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("英文級別（CEFR）", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Levels.all.forEach { lv ->
                        FilterChip(selected = level == lv, onClick = { onLevel(lv) }, label = { Text(lv) })
                    }
                }
                TextButton(onClick = onRetest) { Text(if (level == null) "做分級測驗" else "重新做分級測驗") }
                Text("每次練習題數", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 8.dp))
                Text("Part 5 單句填空", style = MaterialTheme.typography.bodySmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(5, 10, 15, 20, 30).forEach { n ->
                        FilterChip(selected = part5Size == n, onClick = { onPart5Size(n) }, label = { Text("$n 題") })
                    }
                }
                Text("做完這幾題就交卷看詳解。正式考試 Part 5 是 30 題。", style = MaterialTheme.typography.bodySmall)
                Text("連線", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 8.dp, bottom = 4.dp))
                OutlinedTextField(u, { u = it }, label = { Text("伺服器網址") }, singleLine = true)
                Text("USB 開發：http://127.0.0.1:8000（需 adb reverse）\nTailscale：https://<Mac 名稱>.<tailnet>.ts.net",
                     style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 8.dp))
                OutlinedTextField(t, { t = it }, label = { Text("Token") }, singleLine = true,
                                  visualTransformation = PasswordVisualTransformation())
                Text("背景自動同步", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 16.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(0 to "關閉", 1 to "每 1 小時", 3 to "每 3 小時").forEach { (hours, label) ->
                        FilterChip(selected = h == hours, onClick = { h = hours }, label = { Text(label) })
                    }
                }
                Text("有網路、而且連得到 Mac 時才會成功；連不到就等下一輪。",
                     style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(onClick = { onSave(u, t, h) }) { Text("儲存並同步") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}
