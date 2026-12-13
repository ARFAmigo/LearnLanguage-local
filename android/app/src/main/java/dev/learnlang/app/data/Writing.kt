package dev.learnlang.app.data

import java.time.LocalDate
import java.util.UUID
import kotlinx.serialization.Serializable

@Serializable
data class WritingLog(
    val task: String, val day: String, val first: String, val result: String,
    val hint: Int, val seconds: Int, val lang: String = "en",
    val usedTips: Map<String,Int> = emptyMap(),
    val uid: String = UUID.randomUUID().toString(), val synced: Boolean = false
)

@Serializable
data class WritingDraft(
    val task: String, val uid: String = UUID.randomUUID().toString(), val text: String = "", val mode: Int = 0, val order: List<Int> = emptyList(),
    val hints: Map<String,Int> = emptyMap(), val help: Int = 0, val first: String = "",
    val feedback: String = "", val submitted: String = "", val seconds: Int = 0,
    val firstText: String = "", // first submitted wording, kept for local comparison when it was unlisted
    val lang: String = "en"
) {
    fun switch(to: Int) = copy(mode = to, order = if (to == mode) order else emptyList(),
        help = maxOf(help, if (to == 0) 0 else 4))
    fun reveal(word: String, level: Int) = copy(hints = hints + (word to level), help = maxOf(help, level))
    fun outcome() = when {
        feedback == "check" -> "check"
        feedback != "ok" -> "review"
        first == "check" -> "alt"    // first wording was unlisted (maybe right), then switched to a listed one
        first != "ok" -> "fixed"
        help >= 4 -> "sort"
        help > 0 -> "hint"
        else -> "solo"
    }
}

data class Piece(val text: String, val reading: String? = null, val optional: Boolean = false)
data class WordHelp(val zh: String, val lemma: String, val phrase: String)

private val CONTRACTIONS = listOf(
    " won't " to " will not ", " can't " to " can not ", " cannot " to " can not ", " shan't " to " shall not ",
    "n't " to " not ", "'ll " to " will ", "'re " to " are ", "'ve " to " have ", " i'm " to " i am ", "'d " to " would ",
)

fun normalizeWriting(text: String, lang: String = "en"): String {
    if (lang != "en") return text.trim()
    var t = " " + text.trim().lowercase().replace('’','\'').replace(Regex("[.!?]+$"), "")
        .replace(",", " ").replace(Regex("\\s+"), " ").trim() + " "
    // Expand unambiguous contractions so "didn't received" is compared like "did not received".
    for ((short, long) in CONTRACTIONS) t = t.replace(short, long)
    return t.replace(Regex("\\s+"), " ").trim()
}

data class WritingTask(
    val id: String, val topic: String, val zh: String, val chunks: List<Piece>,
    val answers: List<String>, val tips: List<WordHelp>, val mistake: String, val note: String, val wrongPart: String, val rightPart: String,
    val lang: String = "en"
) {
    // Match a known error only inside a reviewed sentence, including the alternate order.
    fun correction(input: String): Pair<String, String>? {
        val source = normalizeWriting(input,lang)
        val from = normalizeWriting(wrongPart,lang)
        val replacement = normalizeWriting(rightPart,lang)
        if (from.isEmpty() || replacement.isEmpty()) return null
        return if (answers.any { model ->
            val padded = " ${normalizeWriting(model,lang)} "
            // only models that contain the right form can show where the mistake is
            " $replacement " in padded && padded.replace(" $replacement ", " $from ").trim() == source
        }) from to replacement else null
    }

    fun grade(input: String): String {
        val normalized = normalizeWriting(input, lang)
        return when {
            answers.any { normalizeWriting(it, lang) == normalized } -> "ok"
            correction(input) != null -> "error"
            else -> "check"
        }
    }

    fun tiles(words: Boolean): List<Piece> {
        val source = if (words && lang == "en") chunks.flatMap { it.text.split(" ").map(::Piece) } else chunks
        val mixed = source.shuffled(kotlin.random.Random(id.hashCode()))
        return if (mixed == source) mixed.drop(1) + mixed.first() else mixed
    }
}

val writingBank by lazy {
    // Each line is an authored sentence. Only perimeter time/reason phrases may move.
    val rows = """
past|我昨天寄出了發票。|I/sent/the invoice/yesterday|寄出/send/發票/invoice|send|I mailed the invoice yesterday
past|她上週買了這台電腦。|she/bought/this computer/last week|買/buy/電腦/computer|buy|She purchased this computer last week
past|我昨天和同事吃了午餐。|I/ate/lunch with my colleague/yesterday|吃/eat/同事/colleague|eat|I had lunch with my coworker yesterday
past|我們昨晚搭計程車回家。|we/took/a taxi home/last night|搭/take/計程車/taxi|take|We took a cab home last night
past|他上個月寫了這份報告。|he/wrote/this report/last month|寫/write/報告/report|write|He prepared this report last month
habit|她每天早上查看電子郵件。|she/checks/her email/every morning|查看/check/電子郵件/email|check|She checks her emails every morning
habit|他每天搭火車上班。|he/takes/the train to work/every day|搭/take/火車/train|take|He goes to work by train every day
habit|她每週五打電話給客戶。|she/calls/her clients/every Friday|打電話/call/客戶/client|call|She calls her customers every Friday
habit|他每週更新行事曆。|he/updates/his calendar/every week|更新/update/行事曆/calendar|update|He updates his calendar weekly
habit|她每天晚上練習英文。|she/practices/English/every evening|練習/practice/英文/English|practice|She practises English every evening
plan|我們打算明天確認預約。|we/plan to/confirm/the reservation/tomorrow|確認/confirm/預約/reservation|confirming|We plan to confirm the booking tomorrow
plan|我打算下週拜訪客戶。|I/plan to/visit/the client/next week|拜訪/visit/客戶/client|visiting|I intend to visit the client next week
plan|我們打算今晚完成報告。|we/plan to/finish/the report/tonight|完成/finish/報告/report|finishing|We plan to complete the report tonight
plan|我打算明天寄出包裹。|I/plan to/send/the package/tomorrow|寄出/send/包裹/package|sending|I plan to mail the package tomorrow
plan|我們打算下個月雇用一位設計師。|we/plan to/hire/a designer/next month|雇用/hire/設計師/designer|hiring|We intend to hire a designer next month
reason|因為天氣不好，我們決定延後會議。|we/decided to/postpone/the meeting/because of bad weather|延後/postpone/會議/meeting|because bad weather|Because the weather was bad, we decided to put off the meeting
reason|因為停電，我們決定取消簡報。|we/decided to/cancel/the presentation/because of a power outage|取消/cancel/簡報/presentation|because a power outage|We decided to cancel the presentation because there was a power outage
reason|因為大雨，我決定搭計程車。|I/decided to/take/a taxi/because of the heavy rain|搭/take/計程車/taxi|because the heavy rain|I decided to take a cab because of the heavy rain
reason|因為暴風雨，他們決定關閉商店。|they/decided to/close/the store/because of the storm|關閉/close/商店/store|because the storm|They decided to shut the store because of the storm
reason|因為交通壅塞，她決定搭火車。|she/decided to/take/the train/because of heavy traffic|搭/take/火車/train|because heavy traffic|She decided to take the train because traffic was heavy
request|可以請你確認地址嗎？|could you/confirm/the address/please|確認/confirm/地址/address|confirming|Can you confirm the address please
request|可以請你打開窗戶嗎？|could you/open/the window/please|打開/open/窗戶/window|opening|Would you mind opening the window
request|可以請你檢查這份文件嗎？|could you/check/this document/please|檢查/check/文件/document|checking|Can you check this document please
request|可以請你重複這個問題嗎？|could you/repeat/the question/please|重複/repeat/問題/question|repeating|Can you repeat the question please
request|可以請你寄給我收據嗎？|could you/send/me the receipt/please|寄/send/收據/receipt|sending|Could you send the receipt to me please
future|我們明天會討論預算。|we/will/discuss/the budget/tomorrow|討論/discuss/預算/budget|discussed|We'll discuss the budget tomorrow
future|他下週會聯絡供應商。|he/will/contact/the supplier/next week|聯絡/contact/供應商/supplier|contacts|He'll contact the supplier next week
future|我今晚會預訂機票。|I/will/book/a flight/tonight|預訂/book/機票/flight|booked|I'll book a flight tonight
future|她明天會帶合約來。|she/will/bring/the contract/tomorrow|帶/bring/合約/contract|brings|She'll bring the contract tomorrow
future|我們下週會公布結果。|we/will/announce/the results/next week|公布/announce/結果/result|announced|We'll announce the results next week
negative|我昨天沒收到回覆。|I/did not/receive/a reply/yesterday|收到/receive/回覆/reply|received|I didn't receive a reply yesterday
negative|她昨晚沒吃晚餐。|she/did not/eat/dinner/last night|吃/eat/晚餐/dinner|ate|She didn't have dinner last night
negative|我們上週沒有更改行程。|we/did not/change/the itinerary/last week|更改/change/行程/itinerary|changed|We didn't change the itinerary last week
negative|他昨天沒有參加會議。|he/did not/attend/the meeting/yesterday|參加/attend/會議/meeting|attended|He didn't attend the meeting yesterday
negative|他們上個月沒有支付租金。|they/did not/pay/the rent/last month|支付/pay/租金/rent|paid|They didn't pay the rent last month
must|我們今天必須提交申請表。|we/must/submit/the application form/today|提交/submit/申請表/application form|submitting|We have to submit the application form today
must|你明天必須歸還鑰匙。|you/must/return/the key/tomorrow|歸還/return/鑰匙/key|returned|You have to return the key tomorrow
must|我今天必須更新密碼。|I/must/update/my password/today|更新/update/密碼/password|updated|I have to update my password today
must|她今晚必須完成簡報。|she/must/finish/the presentation/tonight|完成/finish/簡報/presentation|finishes|She has to complete the presentation tonight
must|他今天必須簽署合約。|he/must/sign/the contract/today|簽署/sign/合約/contract|signs|He has to sign the contract today
""".trim().lines()
    val topics = mapOf("past" to "過去式", "habit" to "日常習慣", "plan" to "計畫與不定詞",
        "reason" to "說明原因", "request" to "禮貌請求", "future" to "未來式",
        "negative" to "過去式否定", "must" to "表達必要性")
    rows.mapIndexed { i, line ->
        val p = line.split('|')
        val type = p[0]
        val words = p[2].split('/')
        val help = p[3].split('/')
        val verb = if (type in listOf("past","habit","request")) 1 else 2
        val wrong = if (type == "reason") words.lastIndex else verb
        val fixed = words[wrong]
        val note = when (type) {
            "reason" -> "because of 後面接名詞片語；because 後面要接有主詞和動詞的完整子句，例如 because it rained。"
            "habit" -> "描述習慣用現在簡單式。主詞是第三人稱單數，這裡用 $fixed。"
            "past" -> "這件事已經發生，這裡用過去式 $fixed。"
            else -> "這裡 ${words[verb-1]} 後接原形動詞 $fixed。"
        }
        fun List<String>.sentence() = joinToString(" ").replaceFirstChar { it.uppercase() } +
            if (type == "request") "?" else "."
        val alt = if (type == "request") listOf(words[0], "please") + words.drop(1).dropLast(1)
            else listOf(words.last()) + words.dropLast(1)
        val combo = help[1]+" "+words[verb+1]
        val accepted = mutableListOf(words.sentence(), alt.sentence(), p[5])
        if (type == "request") {
            accepted += words.dropLast(1).sentence()
            accepted += (listOf("please") + words.dropLast(1)).sentence()
            // the paraphrase with please before the verb: "Could you please send the receipt to me?"
            Regex("^(\\w+ you) (.+) please$", RegexOption.IGNORE_CASE).find(p[5])?.let { m ->
                accepted += "${m.groupValues[1]} please ${m.groupValues[2]}?"
            }
        }
        if (type == "negative") accepted += accepted.take(2).map { it.replace("did not","didn't") }
        if (type == "reason" && help[1]=="postpone") accepted += accepted.take(2).map { it.replace("postpone","put off") }
        WritingTask("$type-${i%5}", topics.getValue(type), p[1], words.map(::Piece), accepted,
            listOf(WordHelp(help[0],help[1],combo), WordHelp(help[2],help[3],combo)),
            words.toMutableList().apply { set(wrong, p[4]) }.sentence(), note, p[4], fixed)
    }.sortedBy { it.id.last() }
}

fun Coach.nextWriting(today: LocalDate, due: Set<String>): WritingTask {
    val history = writing.filter { it.lang == "en" }
    val seen = history.withIndex().associateBy { it.value.task }
    val rates = writingRates().associateBy { it.name }
    val previous = history.associateBy { it.task.substringBefore('-') }
    return writingBank.minBy { q ->
        val last = previous[q.id.substringBefore('-')]
        val age = last?.let { today.toEpochDay() - LocalDate.parse(it.day).toEpochDay() }
        val repeat = seen[q.id]
        (if (repeat == null) 0 else 10000 + repeat.index + if (last?.task == q.id) 1000 else 0) +
            (if (age != null && age < 2) 500 else 0) -
            (if (age != null && age >= 2 && last.first != "check" && last.result !in listOf("solo","check")) 40 else 0) -
            (if (age != null && age >= 2) ((rates[q.topic]?.priority ?: 0.0)*100).toInt() else 0) -
            (if (q.tips.any { it.lemma in due }) 30 else 0)
    }
}
