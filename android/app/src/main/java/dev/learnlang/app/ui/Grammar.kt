package dev.learnlang.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.learnlang.app.data.*

internal data class Lesson(val title: String, val rule: String, val example: String, val translation: String,
                           val trap: String, val prompt: String, val answer: String)

internal val lessons = listOf(
    Lesson("被動語態", "先找誰做事。主詞是接受動作的人或物時，可以用 be 加過去分詞。", "The order was confirmed yesterday.",
        "訂單昨天已確認。", "訂單不會自己確認。must be confirmed 裡的 be 也不能漏掉。", "The invoice must be ____ today. (pay)", "paid"),
    Lesson("動詞原形", "can、will、must、should 後面先接原形動詞。", "She can handle the request.",
        "她能處理這項需求。", "主詞是 she，動詞也不用加 s，因為前面有 can。", "The manager will ____ us. (call)", "call"),
    Lesson("副詞", "說明動作怎麼做時，常用副詞。先找它修飾哪個動詞。", "Please check the figures carefully.",
        "請仔細核對數字。", "careful 形容人很細心，carefully 說明怎麼核對。", "Please speak ____. (slow)", "slowly"),
    Lesson("連接詞", "先看後面有沒有主詞和動詞。because 接子句，because of 接名詞片語。", "We stayed inside because it was raining.",
        "因為正在下雨，我們待在室內。", "如果只寫 the rain，就要改用 because of the rain。", "We left early ____ the storm. (because / because of)", "because of"),
    Lesson("所有格", "名詞前面用 my、your、our、their 等字，指出東西屬於誰。", "The guests left their bags here.",
        "客人把他們的包包留在這裡。", "their 後面接名詞。theirs 可以單獨用，例如 These bags are theirs.", "Please show ____ ticket. (you)", "your"),
    Lesson("時間介系詞", "幾點用 at，星期幾或特定日期用 on，月份與年份用 in。", "The shop opens at nine on Sundays.",
        "這家店週日九點開門。", "next Monday、last year 前通常不用再放介系詞。", "The event takes place ____ June. (in / at / on)", "in"),
    Lesson("現在完成式", "用 have 或 has 加過去分詞，表示過去發生、和現在仍有關的事。", "The train has already left.",
        "列車已經開走了。", "有明確的過去時間如 yesterday，通常改用簡單過去式。", "She has already ____ the report. (write)", "written"),
    Lesson("截止與持續", "by 是最晚何時要完成，until 是某個狀態或動作持續到何時。", "Please reply by Friday.",
        "請最晚週五回覆。", "可持續等待到週五，用 wait until Friday。", "The store stays open ____ nine. (by / until)", "until"),
    Lesson("主詞與動詞", "先找真正的主詞，暫時跳過 of 後面的補充資訊。", "The list of clients is ready.",
        "客戶名單準備好了。", "clients 雖然是複數，主詞仍是單數的 list。", "The price of these tickets ____ high. (is / are)", "is"),
    Lesson("搭配詞", "把常一起出現的動詞和名詞當成一組記。", "We need to meet the deadline.",
        "我們需要如期完成。", "meet 在這裡表示達到要求，像 meet the requirements。", "Can we ____ the deadline? (meet / arrive)", "meet"),
    Lesson("動名詞", "介系詞後面如果接動作，通常用動詞加 ing。", "We look forward to meeting you.",
        "我們期待與你見面。", "look forward to 的 to 是介系詞，和 want to meet 的 to 用法不同。", "Thank you for ____ us. (help)", "helping"),
    Lesson("關係代名詞", "補充說明前面的名詞。說人可用 who，說物可用 which。", "The technician who fixed the printer is here.",
        "修好印表機的技師在這裡。", "此處 who 是修理的人，指前面的 technician。", "The woman ____ called is our client. (who / which)", "who")
)

@Composable
internal fun MiniLesson(lesson: Lesson, completed: Int, record: (String, Int, Boolean) -> Unit) {
    Text(lesson.rule, style = MaterialTheme.typography.bodyMedium)
    Text(lesson.example, color = Ink.Grammar.color)
    Text(lesson.translation, style = MaterialTheme.typography.bodyMedium)
    Text(lesson.trap, style = MaterialTheme.typography.bodyMedium)
    HorizontalDivider()
    LessonQuiz(lesson, completed, { pos, ok -> record(lesson.title,pos,ok) })
}

@Composable
internal fun GrammarLibrary(state: AppState, vm: AppViewModel) {
    var topic by rememberSaveable { mutableStateOf("") }
    StudyRow("Aa", Ink.Grammar, "文法與搭配詞", "${lessons.size} 堂短課 · 每堂 4 題輪替", "選課") { topic = "list" }
    if (topic.isEmpty()) return
    var attempted by rememberSaveable { mutableStateOf(listOf<String>()) }
    val c = state.coach
    val lesson = lessons.find { it.title == topic }
    val unfinished = state.part5Session?.submittedAt == null && state.part5Session != null
    val available = state.available5().any { it.title == topic }
    AlertDialog(onDismissRequest = { topic = "" }, title = { Text(lesson?.title ?: if (topic == "adaptive") "優先補弱" else "選一堂短課") },
        text = {
            key(topic) {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (topic == "adaptive") {
                        val current by rememberSaveable(attempted.size) {
                            mutableStateOf(c.suggestLesson(lessons.map { it.title },attempted))
                        }
                        val item = lessons.first { it.title == current }
                        val done = c.lessonResults[current].orEmpty().size
                        Text("第 ${attempted.size+1} / 3 題　·　$current", style = MaterialTheme.typography.titleMedium)
                        Text(c.grammarRate(current).summary, color = Ink.Review.color)
                        key(current) {
                            LessonQuiz(item, done, { pos, ok -> vm.recordLesson(current,pos,ok) },
                                next = {
                                    if (attempted.size == 2) topic = "list"
                                    else attempted = attempted + current
                                }, nextLabel = if (attempted.size == 2) "完成 · 看各項表現" else "下一個考點")
                        }
                    } else if (lesson == null) {
                        Button(onClick = { attempted = emptyList(); topic = "adaptive" }, modifier = Modifier.fillMaxWidth()) {
                            Text("優先補弱 · 3 題")
                        }
                        Text("先練較容易錯的兩項，再練一項較少碰到的考點。每答一題就會更新。", style = MaterialTheme.typography.bodySmall)
                        Text("每項最近 12 次 · 答對數／作答數", color = Ink.Reading.color)
                        lessons.forEachIndexed { i, unit ->
                            val rate = c.grammarRate(unit.title)
                            TextButton(onClick = { topic = unit.title }, modifier = Modifier.fillMaxWidth()) {
                                Text("${i+1}　${unit.title}", Modifier.weight(1f))
                                Text(rate.summary, style = MaterialTheme.typography.bodySmall, color = rate.tone())
                            }
                        }
                    } else {
                        MiniLesson(lesson, c.lessonResults[lesson.title].orEmpty().size, vm::recordLesson)
                        if (available) {
                            if (unfinished) Text("先交卷目前的 Part 5，就可以練這個考點。",style=MaterialTheme.typography.bodySmall)
                            else Button(onClick = { topic = ""; vm.topic(lesson.title) }) { Text("加練 Part 5 · 最多 3 題") }
                        }
                    }
                }
            }
        },
        dismissButton = { if (topic != "list") TextButton(onClick = { topic = "list" }) { Text("選課") } },
        confirmButton = { TextButton(onClick = { topic = "" }) { Text("關閉") } })
}
