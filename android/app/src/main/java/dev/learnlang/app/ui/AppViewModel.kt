package dev.learnlang.app.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.learnlang.app.LearnApp
import dev.learnlang.app.SyncScheduler
import dev.learnlang.app.data.ApiException
import dev.learnlang.app.data.MacBatch
import dev.learnlang.app.data.describe
import dev.learnlang.app.data.detail
import dev.learnlang.app.data.AppState
import dev.learnlang.app.data.answerLesson
import dev.learnlang.app.data.DictEntry
import dev.learnlang.app.data.Suggestion
import dev.learnlang.app.data.Word
import dev.learnlang.app.data.PlacementTest
import dev.learnlang.app.data.Question
import dev.learnlang.app.data.Repository
import dev.learnlang.app.data.ReviewItem
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.IOException

sealed interface SyncStatus {
    data object Idle : SyncStatus
    data object Running : SyncStatus
    data object Ok : SyncStatus
    data class Failed(val message: String) : SyncStatus
}

class AppViewModel(app: Application) : AndroidViewModel(app) {

    private val repo: Repository = (app as LearnApp).repository
    val state: StateFlow<AppState> = repo.state

    private val _sync = MutableStateFlow<SyncStatus>(SyncStatus.Idle)
    val sync: StateFlow<SyncStatus> = _sync.asStateFlow()

    init {
        sync()
    }

    fun sync() {
        if (_sync.value == SyncStatus.Running) return
        _sync.value = SyncStatus.Running
        viewModelScope.launch {
            _sync.value = try {
                repo.sync()
                SyncStatus.Ok
            } catch (e: ApiException) {
                SyncStatus.Failed(if (e.code == 401) "Token 不正確" else "伺服器錯誤（${e.code}）")
            } catch (e: IOException) {
                SyncStatus.Failed("連不到 Mac（離線也能照常使用，資料會先存在手機）")
            } catch (e: Exception) {
                SyncStatus.Failed(e.message ?: e.javaClass.simpleName)
            }
        }
    }

    private val _notice = MutableStateFlow<String?>(null)
    val notice: StateFlow<String?> = _notice.asStateFlow()
    fun clearNotice() { _notice.value = null }

    /** Placement test: null = closed, Loading, Ready(test), Failed. */
    sealed interface Placement {
        data object Loading : Placement
        data class Ready(val test: PlacementTest) : Placement
        data class Failed(val message: String) : Placement
    }
    private val _placement = MutableStateFlow<Placement?>(null)
    val placement: StateFlow<Placement?> = _placement.asStateFlow()

    fun openPlacement() = viewModelScope.launch {
        _placement.value = Placement.Loading
        _placement.value = try {
            Placement.Ready(repo.fetchPlacement())
        } catch (e: Exception) {
            Placement.Failed("連不到 Mac，請確認 Tailscale 已連線後再試一次")
        }
    }

    fun closePlacement() { _placement.value = null }

    /** Saves the result locally right away; it is uploaded with the next sync (works offline too). */
    fun finishPlacement(level: String) = viewModelScope.launch {
        repo.setLevel(level, "placement")
        _placement.value = null
        sync()
    }

    fun setLevelManually(level: String) = viewModelScope.launch {
        repo.setLevel(level, "manual")
        sync()
    }

    private val speaker = getApplication<LearnApp>().speaker

    fun speak(text: String) {
        if (!speaker.speak(text)) {
            _notice.value = "這支手機沒有英文語音：到「設定 → 系統 → 語言 → 文字轉語音」安裝英文語音"
        }
    }

    fun setWordStatus(wordId: Int, status: String) = viewModelScope.launch {
        repo.setWordStatus(wordId, status)
        _notice.value = if (status == "known") "已標記為「我會了」，不會再出現在複習裡" else "已排進今天的複習"
        runCatching { repo.sync() }
    }

    suspend fun lookupDict(q: String): DictEntry? = runCatching { repo.lookupDict(q) }.getOrNull()

    suspend fun suggest(q: String): List<Suggestion> = runCatching { repo.suggest(q) }.getOrDefault(emptyList())

    fun addWord(word: String, onAdded: (Word) -> Unit = {}) = viewModelScope.launch {
        try {
            val w = repo.addWord(word)
            _notice.value = "已加入詞卡：${w.lemma}"
            onAdded(w)
        } catch (e: Exception) {
            _notice.value = "加入失敗：連不到 Mac"
        }
    }

    fun setStockCap(cap: Int) = viewModelScope.launch {
        repo.setStockCap(cap)
        runCatching { repo.sync() }
    }

    // ── start / stop generation on the Mac (#18) ───────────────────────────
    private val _batch = MutableStateFlow<MacBatch?>(null)
    val batch: StateFlow<MacBatch?> = _batch.asStateFlow()

    fun refreshBatch() = batchCall("status")
    fun startBatch() = batchCall("start")
    fun stopBatch() = batchCall("stop")
    /** Skip tonight's automatic run, or take that back (#36). */
    fun skipTonight(skip: Boolean) = batchCall(if (skip) "skip" else "resume")

    private fun batchCall(action: String) = viewModelScope.launch {
        try {
            val s = repo.batch(action)
            _batch.value = s
            if (action != "status") _notice.value = s.note ?: s.describe()
        } catch (e: ApiException) {
            if (action != "status") _notice.value = e.detail() ?: "Mac 回覆錯誤（${e.code}）"
        } catch (e: Exception) {
            _batch.value = null
            if (action != "status") _notice.value = "連不到 Mac，請確認 Tailscale 已連線"
        }
    }

    fun requestPacks() = viewModelScope.launch {
        _notice.value = try {
            repo.requestPacks()
            sync()
            "已排程：Mac 有空時就會開始出題（最晚凌晨 2 點）"
        } catch (e: Exception) {
            "連不到 Mac，請確認 Tailscale 已連線"
        }
    }

    // ── Part 5 ──────────────────────────────────────────────────────────────

    // ── mock test (kept in memory while it runs; a finished one is saved to the coach) ──
    private val _mock = MutableStateFlow<MockSession?>(null)
    val mock: StateFlow<MockSession?> = _mock.asStateFlow()
    private val _mockOpen = MutableStateFlow(false)
    val mockOpen: StateFlow<Boolean> = _mockOpen.asStateFlow()

    fun openMock() { _mockOpen.value = true }
    fun closeMock() { _mock.value = null; _mockOpen.value = false }
    fun startMock(exam: dev.learnlang.app.data.MockExam) { _mock.value = MockSession(exam) }
    fun updateMock(change: (MockSession) -> MockSession) { _mock.value = _mock.value?.let(change) }

    fun finishMock() {
        val session = _mock.value ?: return
        if (session.phase == MockPhase.Done) return
        val used = session.readingUsed()
        _mock.value = session.copy(phase = MockPhase.Done, readingUsedSec = used)
        viewModelScope.launch {
            repo.submitMock(session.exam, session.picks, used)
            runCatching { repo.sync() }
        }
    }

    private val _part5Open = MutableStateFlow(false)
    val part5Open: StateFlow<Boolean> = _part5Open.asStateFlow()

    fun recordLesson(title: String, position: Int, correct: Boolean) {
        coach { it.answerLesson(title, position, correct) }
    }

    fun coach(change: (dev.learnlang.app.data.Coach) -> dev.learnlang.app.data.Coach) =
        viewModelScope.launch { repo.coach(change) }

    fun unsure(id: Int) = viewModelScope.launch {
        repo.updatePart5 { it.copy(unsure = if (id in it.unsure) it.unsure - id else it.unsure + id) }
    }

    fun report(id: Int, reason: String) = viewModelScope.launch {
        repo.coach { it.copy(reports = it.reports + (id to reason)) }
        sync()
    }

    fun topic(name: String) = viewModelScope.launch {
        repo.startPart5(topic = name)
        if (state.value.part5Session != null) _part5Open.value = true
    }

    fun openPart5() = practice(false, null)

    fun practice(review: Boolean, count: Int?) = viewModelScope.launch {
        repo.startPart5(review, count)
        if (state.value.part5Session != null) _part5Open.value = true
        else _notice.value = "手機上沒有 Part 5 題目了，同步後就會補上"
    }

    /** Leaves the screen; an unfinished set stays saved for later. */
    fun leavePart5(elapsedSec: Int) = viewModelScope.launch {  // -1: time is saved by the screen itself
        if (elapsedSec >= 0) repo.updatePart5 { it.copy(elapsedSec = elapsedSec) }
        _part5Open.value = false
    }

    fun savePart5Time(elapsedSec: Int) = viewModelScope.launch {
        repo.updatePart5 { it.copy(elapsedSec = elapsedSec) }
    }

    fun choosePart5(questionId: Int, letter: String, elapsedSec: Int) = viewModelScope.launch {
        repo.updatePart5 { it.copy(draft = it.draft + (questionId to letter), elapsedSec = elapsedSec) }
    }

    fun gotoPart5(index: Int, elapsedSec: Int) = viewModelScope.launch {
        repo.updatePart5 { it.copy(current = index, elapsedSec = elapsedSec) }
    }

    fun submitPart5(elapsedSec: Int) = viewModelScope.launch {
        repo.submitPart5(elapsedSec)
        runCatching { repo.sync() } // upload answers and refill questions
    }

    fun closePart5(again: Boolean) = viewModelScope.launch {
        repo.closePart5()
        _part5Open.value = false
        if (again) openPart5()
    }

    fun setPart5Size(n: Int) = viewModelScope.launch { repo.setPart5Size(n) }

    fun setPart5Cap(cap: Int) = viewModelScope.launch {
        repo.setPart5Cap(cap)
        runCatching { repo.sync() }
    }

    fun answer(q: Question, chosen: String) = viewModelScope.launch { repo.answerQuestion(q, chosen) }
    fun grade(item: ReviewItem, recalled: Boolean) = viewModelScope.launch { repo.gradeReview(item, recalled) }
    fun lookup(word: String, sentence: String?, packId: Int?) = viewModelScope.launch { repo.addLookup(word, sentence, packId) }
    fun saveSettings(url: String, token: String, syncHours: Int) = viewModelScope.launch {
        repo.setServer(url, token)
        repo.setSyncInterval(syncHours)
        SyncScheduler.apply(getApplication(), syncHours)
        sync()
    }
}
