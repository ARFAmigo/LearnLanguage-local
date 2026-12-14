package dev.learnlang.app.ui

import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

internal data class QuickQuestion(val stem: String, val answer: String, val other: String, val why: String) {
    val options get() = if (stem.hashCode() % 2 == 0) listOf(answer, other) else listOf(other, answer)
}

private fun quiz(stem: String, answer: String, other: String, why: String) = QuickQuestion(stem, answer, other, why)

internal fun Lesson.practice(): List<QuickQuestion> {
    fun first(other: String, why: String) = quiz(prompt.substringBefore(" ("), answer, other, why)
    return when (title) {
        "被動語態" -> listOf(
            first("pay", "發票是被付款的對象。must be 後面接 pay 的過去分詞 paid。"),
            quiz("All bags are ____ at the entrance.", "checked", "check", "包包是被檢查的東西。are 加上過去分詞 checked 表示被動。"),
            quiz("The room was ____ by a guest.", "booked", "booking", "by a guest 告訴你誰訂了房。房間是被預訂的，所以用 was booked。"),
            quiz("The results will be ____ tomorrow.", "announced", "announce", "結果將被公布。will 後面用 be，接著用過去分詞 announced。"))
        "動詞原形" -> listOf(
            first("calls", "即使主詞是單數，will 後面也用原形 call。"),
            quiz("She can ____ three languages.", "speak", "speaks", "can 已經表示能力，後面的 speak 不加 s。"),
            quiz("You should ____ a copy.", "keep", "kept", "should 表示建議，後面用 keep。kept 是過去式或過去分詞。"),
            quiz("Each visitor must ____ in.", "sign", "signs", "sign in 是簽到。must 後面接原形，主詞是單數也一樣。"))
        "副詞" -> listOf(
            quiz("Please answer the email ____.", "promptly", "prompt", "這裡說明怎麼回覆，修飾動詞 answer 要用副詞 promptly。prompt 是形容詞，可說 a prompt reply。"),
            quiz("Please read the contract ____.", "carefully", "careful", "這裡說明如何閱讀，用副詞 carefully。careful 可以形容讀者。"),
            quiz("The system works ____.", "reliably", "reliable", "修飾 works 用 reliably。若改成 The system is reliable，才用形容詞。"),
            quiz("She answered the question ____.", "correctly", "correct", "這裡修飾 answered。形容詞 correct 則可用在 the correct answer。"))
        "連接詞" -> listOf(
            first("because", "the storm 只有名詞片語，前面用 because of。若寫 because，後面可接 a storm was coming。"),
            quiz("We waited ____ the bus was late.", "because", "because of", "the bus 是主詞，was 是動詞。後面是完整子句，所以用 because。"),
            quiz("The match was canceled ____ heavy rain.", "because of", "because", "heavy rain 沒有動詞，用 because of。也能改成 because it rained heavily。"),
            quiz("I left ____ I felt sick.", "because", "because of", "I felt sick 已有主詞和動詞。because of 後面則可接 illness。"))
        "所有格" -> listOf(
            first("yours", "後面還有 ticket，所以用 your。yours 本身就能代表你的東西。"),
            quiz("We changed ____ plans.", "our", "ours", "plans 是名詞，前面用 our。ours 可以單獨使用。"),
            quiz("This umbrella belongs to her. It is ____.", "hers", "her", "句尾沒再接 umbrella，用 hers 代表 her umbrella。"),
            quiz("The drivers checked ____ mirrors.", "their", "theirs", "mirrors 前面用 their 指出是誰的後照鏡。theirs 後面不再接名詞。"))
        "時間介系詞" -> listOf(
            first("on", "June 只指定月份，用 in。加上日期就改用 on June 5。"),
            quiz("The train arrives ____ 8:30.", "at", "on", "8:30 是明確時刻，用 at。"),
            quiz("The meeting is ____ Monday.", "on", "in", "星期幾用 on。若加上 next，直接說 next Monday。"),
            quiz("The branch opened ____ 2020.", "in", "at", "2020 是年份，用 in。at 通常用於具體時刻。"))
        "現在完成式" -> listOf(
            first("wrote", "has 後面需要過去分詞 written。wrote 是簡單過去式。"),
            quiz("We have already ____ lunch.", "eaten", "ate", "eat 的三態是 eat、ate、eaten。have 後面用第三個。"),
            quiz("The courier has just ____.", "arrived", "arrive", "has just 表示剛剛發生，arrive 的過去分詞是 arrived。"),
            quiz("They have never ____ this film.", "seen", "saw", "have never 表示至今從未做過。see 的過去分詞是 seen。"))
        "截止與持續" -> listOf(
            first("by", "stays open 是持續營業的狀態，用 until 指出結束時間。"),
            quiz("Please submit the form ____ noon.", "by", "until", "交表是一次完成的動作，用 by 指出最晚的期限。until 用在一直持續的狀態，例如 wait until noon。"),
            quiz("We kept working ____ midnight.", "until", "by", "kept working 描述一直工作，until 表示持續到午夜。"),
            quiz("The fee must be paid ____ Friday.", "by", "until", "付款是一次完成的動作，要在期限前做完，用 by。by Friday 包含星期五當天。"))
        "主詞與動詞" -> listOf(
            first("are", "先遮住 of these tickets，剩下 The price is high。動詞要配合單數 price。"),
            quiz("The names on the list ____ correct.", "are", "is", "主詞是複數 names。on the list 只是補充這些名字在哪裡。"),
            quiz("Each of the rooms ____ a desk.", "has", "have", "Each 強調每一間，當單數看。rooms 雖是複數，也不改變主詞。"),
            quiz("The keys to the office ____ missing.", "are", "is", "不見的是複數 keys。to the office 補充是哪裡的鑰匙。"))
        "搭配詞" -> listOf(
            first("arrive", "meet the deadline 表示如期完成。arrive 是抵達，不能直接接 the deadline。"),
            quiz("Please ____ attention to the signs.", "pay", "spend", "pay attention to 表示留意。spend 常接時間或金錢。"),
            quiz("We need to ____ a decision today.", "make", "do", "做決定用 make a decision。do 常用在 do a task 這類執行工作上。"),
            quiz("Could you ____ a reservation for two?", "make", "do", "訂位常說 make a reservation。for two 表示兩人。"))
        "動名詞" -> listOf(
            first("help", "for 是介系詞，後面接動作時寫 helping。"),
            quiz("We look forward to ____ you.", "seeing", "see", "這個 to 是介系詞，後面用 seeing。若改成 hope to see 才接原形。"),
            quiz("Please check the address before ____ the parcel.", "sending", "send", "before 後面省略主詞時可用 sending。也能改成 before you send。"),
            quiz("She is interested in ____ Japanese.", "learning", "learn", "interested in 後面可以接名詞或動名詞，所以用 learning。"))
        "關係代名詞" -> listOf(
            first("which", "打電話的是人，who 代替 the woman，在後面的子句裡當主詞。"),
            quiz("The printer ____ broke down is new.", "which", "who", "故障的是印表機，指物用 which。這種限定是哪一台的子句，也常用 that。"),
            quiz("The nurse ____ helped me was kind.", "who", "which", "提供協助的是護理師，指人用 who。"),
            quiz("The file ____ contains the data is missing.", "which", "who", "contains 的主詞是檔案，指物用 which，也可以用 that。"))
        else -> error("Missing practice for $title")
    }
}

@Composable
internal fun LessonQuiz(lesson: Lesson, completed: Int, onAnswer: (Int, Boolean) -> Unit,
                        next: (() -> Unit)? = null, nextLabel: String = "下一題") {
    val bank = remember(lesson) { lesson.practice() }
    // Keep the answered card visible until Next. Reopening starts at the next unsolved item.
    var position by rememberSaveable(lesson.title) { mutableIntStateOf(completed) }
    var picked by rememberSaveable(lesson.title) { mutableStateOf("") }
    val idx = position % bank.size
    val q = bank[idx]
    val last = idx == bank.lastIndex
    Text("小測驗　${idx+1} / ${bank.size}　·　第 ${position/bank.size+1} 輪",
        color = Ink.Review.color, style = MaterialTheme.typography.labelLarge)
    Text(q.stem, style = MaterialTheme.typography.titleMedium)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        q.options.forEach { word ->
            OutlinedButton(modifier = Modifier.weight(1f), contentPadding = PaddingValues(6.dp),
                enabled = picked.isEmpty(), onClick = {
                    if (picked.isEmpty()) {
                        picked = word
                        onAnswer(position, word == q.answer)
                    }
                }) { Text(word) }
        }
    }
    if (picked.isNotEmpty()) {
        val ok = picked == q.answer
        Text(if (ok) "答對了！" else "你選了 $picked，這裡用 ${q.answer}。",
            color = if (ok) Ink.Review.color else Ink.Mistake.color)
        Text(q.stem.replace("____",q.answer), style = MaterialTheme.typography.titleMedium)
        Text(q.why)
        Button(onClick = next ?: { position = maxOf(position+1,completed); picked = "" }, modifier = Modifier.fillMaxWidth()) {
            Text(if (next != null) nextLabel else if (last) "本輪完成 · 再練一輪" else "下一題")
        }
    }
}
