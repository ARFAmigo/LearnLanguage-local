package dev.learnlang.app.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import java.io.File
import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.UUID

/**
 * Offline-first store: everything lives in one JSON file; the server is contacted only by [sync].
 * Answers and lookups are queued locally and uploaded with a client_uuid, so resending is harmless.
 */
class Repository(private val file: File, defaultServer: String, defaultToken: String) {

    private val mutex = Mutex()
    private val syncMutex = Mutex()
    private val _state = MutableStateFlow(load(defaultServer, defaultToken))
    val state: StateFlow<AppState> = _state.asStateFlow()

    private val defaultServer = defaultServer

    private fun load(defaultServer: String, defaultToken: String): AppState {
        val saved = runCatching { AppJson.decodeFromString<AppState>(file.readText()) }.getOrNull() ?: AppState()
        return saved.copy(
            // Unless the user typed a URL in Settings, follow the build default (e.g. USB → Tailscale).
            serverUrl = if (saved.serverUrlCustom && saved.serverUrl.isNotBlank()) saved.serverUrl else defaultServer,
            token = saved.token.ifBlank { defaultToken },
        )
    }

    private suspend fun update(transform: (AppState) -> AppState) = mutex.withLock {
        val next = transform(_state.value)
        _state.value = next
        withContext(Dispatchers.IO) {
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(AppJson.encodeToString(next))
            tmp.renameTo(file) // atomic replace
        }
    }

    // ── local actions (work offline) ────────────────────────────────────────

    suspend fun answerQuestion(question: Question, chosen: String) = update { s ->
        if (question.id in s.answers) return@update s
        s.copy(
            answers = s.answers + (question.id to chosen),
            pendingAttempts = s.pendingAttempts + AttemptIn(
                clientUuid = UUID.randomUUID().toString(), kind = "question", questionId = question.id,
                questionVersion = question.version, chosen = chosen, answeredAt = OffsetDateTime.now().toString(),
            ),
        )
    }

    suspend fun gradeReview(item: ReviewItem, recalled: Boolean) = update { s ->
        s.copy(
            reviewedOn = s.reviewedOn + (item.id to LocalDate.now().toString()),
            pendingAttempts = s.pendingAttempts + AttemptIn(
                clientUuid = UUID.randomUUID().toString(), kind = "review", reviewItemId = item.id,
                selfGrade = if (recalled) "recalled" else "forgot", answeredAt = OffsetDateTime.now().toString(),
            ),
        )
    }

    suspend fun addLookup(word: String, sentence: String?, packId: Int?) = update { s ->
        val clean = word.trim().trim('.', ',', '!', '?', ':', ';', '"', '\'', '(', ')')
        if (clean.isEmpty() || s.lookups.any { it.rawWord.equals(clean, ignoreCase = true) }) return@update s
        val uuid = UUID.randomUUID().toString()
        s.copy(
            pendingLookups = s.pendingLookups + LookupIn(uuid, rawWord = clean, contextSentence = sentence, packId = packId),
            lookups = s.lookups + LookupEntry(uuid, clean, sentence, createdAt = OffsetDateTime.now().toString()),
        )
    }

    suspend fun setServer(url: String, token: String) = update {
        val u = url.trim().ifBlank { defaultServer }
        it.copy(serverUrl = u, serverUrlCustom = u != defaultServer, token = token.trim())
    }

    suspend fun requestPacks() = withContext(Dispatchers.IO) {
        val s = _state.value
        Api(s.serverUrl, s.token).requestPacks()
    }

    suspend fun batch(action: String): MacBatch = withContext(Dispatchers.IO) {
        val s = _state.value
        val api = Api(s.serverUrl, s.token)
        when (action) {
            "start" -> api.batchStart()
            "stop" -> api.batchStop()
            "skip" -> api.batchSkipTonight()
            "resume" -> api.batchResumeTonight()
            else -> api.batchStatus()
        }
    }

    suspend fun setSyncInterval(hours: Int) = update { it.copy(syncIntervalHours = hours) }

    // ── sync ────────────────────────────────────────────────────────────────

    /** Upload queued work, then download review items, new packs and word updates. */
    suspend fun sync() = syncMutex.withLock { withContext(Dispatchers.IO) { syncOnce() } }

    /** The sets shipped in the app (assets/sets.txt); LearnApp fills this in. */
    var builtInSets: () -> List<PracticeSet> = { emptyList() }

    private suspend fun fillReadingZh(api: Api) {
        val ask = neededZh(_state.value, builtInSets())
        if (ask.texts.isEmpty() && ask.words.isEmpty()) return
        val notes = runCatching { api.zh(ask) }.getOrNull() ?: return   // an older Mac without /zh: not an error
        update { s -> s.copy(zh = s.zh.withZh(notes)) }
    }

    private suspend fun fillPart5Notes(api: Api) {
        val ids = _state.value.part5Items.needingNotes().take(500)
        if (ids.isEmpty()) return
        val notes = runCatching { api.part5Notes(ids) }.getOrNull() ?: return
        update { s -> s.copy(part5Items = s.part5Items.withNotes(notes)) }
    }

    private suspend fun syncOnce() {
        val snapshot = _state.value
        val api = Api(snapshot.serverUrl, snapshot.token)

        // 1. upload answers + lookups + acks
        val sent = SyncRequest(
            writing = snapshot.coach.writing.filterNot { it.synced }.take(100).map { it.copy(usedTips = emptyMap()) },
            reports = snapshot.coach.reports,
            part5Cap = snapshot.pendingPart5Cap,
            level = snapshot.level.takeIf { snapshot.levelDirty },
            wordStatus = snapshot.pendingWordStatus,
            stockCap = snapshot.pendingStockCap,
            attempts = snapshot.pendingAttempts, lookups = snapshot.pendingLookups,
            ackedPackIds = snapshot.pendingAcks, since = snapshot.reviewSince,
        )
        val resp = api.sync(sent)
        applySync(sent, resp)
        val ready = resp.exercises.filter { set ->
            if (!set.audio) true else {
                val dest = File(file.parentFile, "exercise-${set.id}.wav")
                dest.isFile || runCatching { api.downloadAudio(set.id, dest) }.isSuccess
            }
        }
        update { s -> s.copy(coach = s.coach.copy(
            exercises = (ready + s.coach.exercises).distinctBy { it.id }.sortedBy { it.id },
            quality = resp.quality)) }

        // 2. new packs; acknowledge them only after they are saved locally.
        //    With no local packs (fresh install or cleared data) ask the server to restore everything,
        //    including packs this phone had acknowledged before and the answers already uploaded.
        //    The phone keeps at most KEEP_UNFINISHED unfinished packs; the rest of the stock stays on the Mac.
        val restore = _state.value.packs.isEmpty() && _state.value.part5Items.isEmpty()
        val known = _state.value.packs.map { it.id }.toSet()
        val room = KEEP_UNFINISHED - unfinishedPacks(_state.value)
        val fresh = when {
            restore -> api.packs(limit = KEEP_FINISHED + KEEP_UNFINISHED, restore = true)
            room > 0 -> api.packs(limit = room, restore = false)
            else -> emptyList()
        }.filter { it.id !in known }
        // Part 5 questions: keep KEEP_PART5 unanswered on the phone
        val knownP5 = _state.value.part5Items.map { it.id }.toSet()
        val p5Room = KEEP_PART5 - unansweredPart5(_state.value)
        val freshP5 = when {
            restore -> api.packs(limit = 100, restore = true, kind = "part5")
            p5Room > 0 -> api.packs(limit = p5Room, restore = false, kind = "part5")
            else -> emptyList()
        }.filter { it.id !in knownP5 }
        if (freshP5.isNotEmpty()) update { s ->
            val restoredAnswers = freshP5.flatMap { p -> p.questions.mapNotNull { q -> q.answered?.let { q.id to it } } }
                .filter { (id, _) -> id !in s.answers }
            val answers = s.answers + restoredAnswers
            s.copy(part5Items = prunePart5(s.part5Items + freshP5, answers, s.part5Session), answers = answers,
                   pendingAcks = (s.pendingAcks + freshP5.map { it.id }).distinct())
        }
        if (fresh.isNotEmpty()) update { s ->
            val restoredAnswers = fresh.flatMap { p -> p.questions.mapNotNull { q -> q.answered?.let { q.id to it } } }
                .filter { (id, _) -> id !in s.answers }
            s.copy(
                packs = pruneFinished(s.packs + fresh, s.answers + restoredAnswers),
                answers = s.answers + restoredAnswers,
                pendingAcks = (s.pendingAcks + fresh.map { it.id }).distinct(),
            )
        }
        val acks = _state.value.pendingAcks
        if (acks.isNotEmpty()) {
            val ackReq = SyncRequest(ackedPackIds = acks, since = _state.value.reviewSince)
            applySync(ackReq, api.sync(ackReq))
        }

        // 2b. Chinese for Part 5 questions downloaded before their translation existed (#11); an older
        //     server without the endpoint is not an error
        fillPart5Notes(api)
        fillReadingZh(api)

        // 3. dictionary words and edges
        val words = api.words(_state.value.wordsSince)
        update { s ->
            val byId = s.words.associateBy { it.id }.toMutableMap()
            words.words.forEach { byId[it.id] = it }
            s.copy(words = byId.values.sortedBy { it.lemma.lowercase() }, wordsSince = words.serverTime,
                   lastSyncAt = OffsetDateTime.now().toString())
        }
    }

    private suspend fun applySync(sent: SyncRequest, resp: SyncResponse) = update { s ->
        val handled = (resp.acceptedAttempts + resp.duplicateAttempts + resp.rejectedAttempts.map { it.clientUuid }).toSet()
        val sentLookups = sent.lookups.map { it.clientUuid }.toSet()
        val results = resp.lookups.associateBy { it.clientUuid }
        val items = s.reviewItems.associateBy { it.id }.toMutableMap()
        resp.reviewItems.forEach { items[it.id] = it }
        resp.blockedReviews.forEach { items.remove(it) }
        s.copy(
            coach = s.coach.copy(writing = s.coach.writing.map {
                if (it.uid in resp.writingAck) it.copy(synced = true) else it
            }, blocked = s.coach.blocked + resp.blocked),
            pendingAttempts = s.pendingAttempts.filterNot { it.clientUuid in handled },
            pendingLookups = s.pendingLookups.filterNot { it.clientUuid in sentLookups },
            pendingAcks = s.pendingAcks - resp.ackedPackIds.toSet(),
            lookups = s.lookups.map { e -> results[e.clientUuid]?.let { e.copy(status = it.status, wordId = it.wordId) } ?: e },
            reviewItems = items.values.sortedBy { it.dueAt },
            reviewSince = resp.serverTime,
            batch = resp.batch ?: s.batch,
            level = newestLevel(s.level, resp.level),
            levelDirty = s.levelDirty && sent.level == null,
            pendingWordStatus = s.pendingWordStatus - sent.wordStatus.toSet(),
            stock = resp.stock?.let { st -> s.pendingStockCap?.takeIf { it != sent.stockCap }?.let { st.copy(cap = it.cap) } ?: st }
                ?: s.stock,
            pendingStockCap = s.pendingStockCap?.takeIf { it != sent.stockCap },
            pendingPart5Cap = s.pendingPart5Cap?.takeIf { it != sent.part5Cap },
        ).let { n ->
            // a cap changed on the phone after this request was built stays visible until it is uploaded
            val local = n.pendingPart5Cap ?: return@let n
            n.copy(stock = n.stock?.let { st -> st.copy(part5 = (st.part5 ?: Part5Stock()).copy(cap = local.cap)) })
        }
    }

    private fun newestLevel(local: LevelIO?, server: LevelIO?): LevelIO? {
        if (local == null || server == null) return local ?: server
        fun at(l: LevelIO) = runCatching { OffsetDateTime.parse(l.setAt).toInstant() }.getOrNull()
        val (a, b) = at(local) to at(server)
        return if (a != null && b != null && b.isAfter(a)) server else local
    }

    /** "known" hides the word from reviews; "learning" brings it back into today's reviews. */
    suspend fun setWordStatus(wordId: Int, status: String) = update { s ->
        val change = WordStatusIn(wordId, status, OffsetDateTime.now().toString())
        val today = LocalDate.now().toString()
        s.copy(
            words = s.words.map { if (it.id == wordId) it.copy(status = status) else it },
            reviewItems = if (status == "learning")
                s.reviewItems.map { if (it.wordId == wordId) it.copy(dueAt = today) else it } else s.reviewItems,
            reviewedOn = if (status == "learning") s.reviewedOn.filterKeys { id ->
                s.reviewItems.none { it.id == id && it.wordId == wordId } } else s.reviewedOn,
            pendingWordStatus = s.pendingWordStatus.filterNot { it.wordId == wordId } + change,
        )
    }

    private fun api() = _state.value.let { Api(it.serverUrl, it.token) }

    suspend fun lookupDict(q: String): DictEntry = withContext(Dispatchers.IO) { api().dict(q) }

    suspend fun suggest(q: String): List<Suggestion> = withContext(Dispatchers.IO) { api().suggest(q) }

    /** Adds a dictionary word to the cards (needs the Mac). */
    suspend fun addWord(word: String): Word {
        val w = withContext(Dispatchers.IO) { api().addWord(word) }
        update { s -> s.copy(words = (s.words.filterNot { it.id == w.id } + w).sortedBy { it.lemma.lowercase() }) }
        return w
    }

    suspend fun setStockCap(cap: Int) = update { s ->
        s.copy(pendingStockCap = StockCapIn(cap, OffsetDateTime.now().toString()),
               stock = (s.stock ?: StockStats()).copy(cap = cap))
    }

    // ── Part 5 sets ─────────────────────────────────────────────────────────

    suspend fun setPart5Size(n: Int) = update { it.copy(part5Size = n) }

    suspend fun setPart5Cap(cap: Int) = update { s ->
        val st = s.stock ?: StockStats()
        s.copy(pendingPart5Cap = StockCapIn(cap, OffsetDateTime.now().toString()),
               stock = st.copy(part5 = (st.part5 ?: Part5Stock()).copy(cap = cap)))
    }

    /** Starts a set with up to part5Size unanswered questions (keeps an unfinished set if there is one). */
    suspend fun coach(change: (Coach) -> Coach) = update { it.copy(coach = change(it.coach)) }

    suspend fun startPart5(review: Boolean = false, count: Int? = null, topic: String? = null) = update { s ->
        if (s.part5Session != null && s.part5Session.submittedAt == null) return@update s
        val ids = if (topic == null) s.practiceIds(review, count ?: s.part5Size)
                  else s.topicIds(topic)
        if (ids.isEmpty()) return@update s.copy(part5Session = null)
        s.copy(part5Session = Part5Session(ids, startedAt = OffsetDateTime.now().toString()))
    }

    suspend fun updatePart5(transform: (Part5Session) -> Part5Session) = update { s ->
        val session = s.part5Session ?: return@update s
        if (session.submittedAt != null) return@update s
        s.copy(part5Session = transform(session))
    }

    /** Hands the set in: chosen answers are recorded (and uploaded); skipped questions come back in a later set. */
    suspend fun submitPart5(elapsedSec: Int) = update { s ->
        val session = s.part5Session ?: return@update s
        if (session.submittedAt != null) return@update s
        val questions = s.part5Items.flatMap { it.questions }.associateBy { it.id }
        val now = OffsetDateTime.now().toString()
        val skills = s.available5().flatMap { p -> p.questions.map { it.id to p.title } }.toMap()
        val valid = session.draft.filterKeys { it in skills }
        val chosen = valid.filterKeys { it !in s.answers }
        val logs = valid.map { (id, letter) ->
            ResultLog(LocalDate.now().toString(), id, skills[id] ?: "綜合", questions.getValue(id).answer == letter,
                      id in session.unsure, elapsedSec / valid.size)
        }
        s.copy(
            coach = s.coach.copy(log = s.coach.log + logs),
            answers = s.answers + chosen,
            pendingAttempts = s.pendingAttempts + chosen.map { (id, letter) ->
                val q = questions.getValue(id)
                AttemptIn(clientUuid = UUID.randomUUID().toString(), kind = "question", questionId = id,
                          questionVersion = q.version, chosen = letter, answeredAt = now)
            },
            part5Session = session.copy(submittedAt = now, elapsedSec = elapsedSec),
        )
    }

    /** Records a finished mock: learning log, mock history (adjusts the plan) and Part 5 answers for the Mac. */
    suspend fun submitMock(exam: MockExam, picks: Map<Int, Char>, readingUsed: Int) = update { s ->
        val day = LocalDate.now().toString()
        val questions = s.part5Items.flatMap { it.questions }.associateBy { it.id }
        val now = OffsetDateTime.now().toString()
        val chosen = exam.part5Answers(picks).filterKeys { it in questions && it !in s.answers }
        s.copy(
            coach = s.coach.copy(log = s.coach.log + exam.logs(picks, day))
                .withMock(exam.record(picks, day, readingUsed), LocalDate.now()),
            answers = s.answers + chosen,
            pendingAttempts = s.pendingAttempts + chosen.map { (id, letter) ->
                val q = questions.getValue(id)
                AttemptIn(clientUuid = UUID.randomUUID().toString(), kind = "question", questionId = id,
                          questionVersion = q.version, chosen = letter, answeredAt = now)
            },
        )
    }

    /** Closes a handed-in set and drops old answered questions. */
    suspend fun closePart5() = update { s ->
        s.copy(part5Session = null, part5Items = prunePart5(s.part5Items, s.answers, null))
    }

    suspend fun setLevel(level: String, source: String) = update {
        it.copy(level = LevelIO(level, source, OffsetDateTime.now().toString()), levelDirty = true)
    }

    suspend fun fetchPlacement(): PlacementTest = withContext(Dispatchers.IO) {
        val s = _state.value
        Api(s.serverUrl, s.token).placement()
    }

    companion object {
        const val KEEP_UNFINISHED = 20  // unfinished packs kept on the phone (the stock lives on the Mac)
        const val KEEP_FINISHED = 30    // finished packs kept for rereading; older ones are dropped

        const val KEEP_PART5 = 60       // unanswered Part 5 questions kept on the phone
        const val KEEP_PART5_DONE = 40  // answered Part 5 questions kept (newest)

        fun unfinishedPacks(s: AppState) = s.packs.count { p -> p.questions.any { it.id !in s.answers } }

        fun unansweredPart5(s: AppState) = s.available5().sumOf { p -> p.questions.count { it.id !in s.answers } }

        fun prunePart5(items: List<Pack>, answers: Map<Int, String>, session: Part5Session?): List<Pack> {
            val inSession = session?.questionIds?.toSet() ?: emptySet()
            val done = items.filter { p -> p.questions.all { it.id in answers } && p.questions.none { it.id in inSession } }
            val drop = done.sortedByDescending { it.id }.drop(KEEP_PART5_DONE).map { it.id }.toSet()
            return items.filterNot { it.id in drop }
        }

        /** Keep every unfinished pack and only the newest finished ones, so the state file stays small. */
        fun pruneFinished(packs: List<Pack>, answers: Map<Int, String>): List<Pack> {
            val finished = packs.filter { p -> p.questions.all { it.id in answers } }
            val drop = finished.sortedByDescending { it.id }.drop(KEEP_FINISHED).map { it.id }.toSet()
            return packs.filterNot { it.id in drop }
        }
    }
}
