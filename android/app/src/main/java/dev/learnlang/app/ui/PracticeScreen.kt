package dev.learnlang.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.learnlang.app.data.*

/** Sub-pages of the practice tab. */
enum class PracticePage { Home, Sets, Reading }

/** Every practice in one place, by section (#4). Sets and short reading open as sub-pages. */
@Composable
fun PracticeScreen(state: AppState, vm: AppViewModel, modifier: Modifier, page: PracticePage, setPage: (PracticePage) -> Unit,
                   recommended: String?, consumed: () -> Unit, openWriting: () -> Unit, openPart5: () -> Unit,
                   openPackId: Int?, openPack: (Int?) -> Unit, openWord: (String) -> Unit = {}) {
    when (page) {
        PracticePage.Sets -> {
            BackHandler { setPage(PracticePage.Home) }
            Column(modifier) {
                TextButton(onClick = { setPage(PracticePage.Home) }, Modifier.padding(start = 8.dp)) { Text("‹ 練習") }
                SetScreen(state.coach, vm, Modifier.weight(1f), recommended, openWriting, consumed, state.zh, openWord)
            }
            return
        }
        PracticePage.Reading -> {
            val pack = state.packs.firstOrNull { it.id == openPackId }
            if (pack != null) {
                PackScreen(pack, state, modifier, onBack = { openPack(null) }, onAnswer = vm::answer, onLookup = vm::lookup,
                           openWord = openWord)
            } else {
                BackHandler { setPage(PracticePage.Home) }
                Column(modifier) {
                    TextButton(onClick = { setPage(PracticePage.Home) }, Modifier.padding(start = 8.dp)) { Text("‹ 練習") }
                    PackListScreen(state, Modifier.weight(1f), onOpen = { openPack(it) })
                }
            }
            return
        }
        PracticePage.Home -> Unit
    }
    val c = state.coach
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
           verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("想多練的時候，從這裡挑。今天的任務在「今日」。", style = MaterialTheme.typography.bodyMedium,
             color = MaterialTheme.colorScheme.onSurfaceVariant)

        Section("聽力")
        PracticeRows(state, vm, openPart5, listening = true)
        StudyRow("P3", Ink.Audio, "對話與獨白", "Part 3／4 題組，聽完再看逐字稿", "選題組") { setPage(PracticePage.Sets) }
        if (c.listenLater.isNotEmpty()) {
            var open by rememberSaveable { mutableStateOf(false) }
            StudyRow("聽", Ink.Audio, "精聽收藏", "${c.listenLater.size} 句待複習", "重聽") { open = true }
            if (open) {
                val saved = remember { c.listenLater.joinToString("\n") }
                ShadowDialog(vm, saved) { open = false }
            }
        }

        Section("閱讀")
        PracticeRows(state, vm, openPart5, listening = false)
        StudyRow("P6", Ink.Grammar, "段落填空與閱讀理解", "Part 6／7 題組", "選題組") { setPage(PracticePage.Sets) }
        StudyRow("文", Ink.Reading, "短文閱讀", "還有 ${Repository.unfinishedPacks(state)} 篇未完成", "選文章",
                 state.packs.isNotEmpty()) { setPage(PracticePage.Reading) }

        Section("造句與文法")
        WritingEntry(c, openWriting)
        GrammarLibrary(state, vm)

        Section("模擬考")
        StudyRow("考", Ink.Reading, "模擬考", "照考試規則計時 · 迷你約 20 分鐘，有空再做", "開始") { vm.openMock() }
    }
}

@Composable
private fun Section(title: String) {
    Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp))
}
