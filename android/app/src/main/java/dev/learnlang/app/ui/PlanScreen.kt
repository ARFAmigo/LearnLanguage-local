package dev.learnlang.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.learnlang.app.data.*
import java.time.LocalDate

private val guidance = listOf(
    "先從 Part 2 短問答和 Part 5 單句開始。每天做完一小組，找出最常卡住的地方。",
    "做 Part 5 時先判斷空格需要哪個詞性，再看選項。交卷後回頭找出句中的線索。",
    "選一篇 Part 6 或 Part 7，圈出題目和原文用不同單字表達的同一件事。",
    "試一組 Part 3 或 Part 4。先聽出人物、問題和下一步，再用逐字稿確認漏聽處。",
    "先回顧沒把握的題目，再用同一考點的新句子確認能不能自己判斷。",
    "輪流做不同題型。比較近期的聽力與閱讀表現，挑一個常錯的地方再練一次。"
)
private fun LocalDate.short() = "${monthValue}/$dayOfMonth"
private fun LocalDate.weekday() = "週" + "一二三四五六日"[dayOfWeek.value-1]

@Composable
private fun Panel(content: @Composable ColumnScope.() -> Unit) {
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
    }
}

@Composable
private fun Meter(label: String, value: Int, target: Int, tone: Color) {
    Row {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Text("$value / $target", color = tone, fontWeight = FontWeight.Bold)
    }
    LinearProgressIndicator(progress = { if (target == 0) 0f else (value.toFloat()/target).coerceAtMost(1f) },
        color = tone, trackColor = tone.copy(alpha = .12f), modifier = Modifier.fillMaxWidth().height(7.dp))
}

@Composable
fun PlanScreen(c: Coach, vm: AppViewModel, modifier: Modifier, close: () -> Unit, sets: () -> Unit, embedded: Boolean = false) {
    BackHandler(enabled = !embedded) { close() }
    var today by remember { mutableStateOf(LocalDate.now()) }
    LaunchedEffect(Unit) {
        while (true) {
            kotlinx.coroutines.delay(30000)
            today = LocalDate.now()
        }
    }
    val plan = remember(c, today) { c.plan(today) }
    val elapsed = plan.filter { it.date <= today }
    val current = plan.indexOfFirst { it.date == today }
    val ended = today > plan.last().date
    val focus = if (ended) plan.lastIndex else current.coerceAtLeast(0)
    var selected by rememberSaveable(c.start, c.days, today, c.paused) { mutableIntStateOf(focus) }
    var page by rememberSaveable { mutableIntStateOf(0) }
    val day = plan[selected.coerceIn(plan.indices)]
    val week = day.index / 7
    val weekDays = plan.drop(week*7).take(7)
    val mint = Color(0xFF80E8CE)
    Column(modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.heightIn(min = 40.dp)) {
            if (!embedded) TextButton(onClick = close) { Text("‹ 今日") }
            Spacer(Modifier.weight(1f))
            Text("TOEIC ${c.target}  ·  ${c.days} 天", style = MaterialTheme.typography.labelLarge)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("週計畫","進度表","設定").forEachIndexed { n, text ->
                FilterChip(selected = page == n, onClick = { page = n }, modifier = Modifier.weight(1f),
                    label = { Text(text) })
            }
        }
        key(page) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 10.dp),
                   verticalArrangement = Arrangement.spacedBy(14.dp)) {
                if (c.paused != null) Text("計畫暫停中，以下是假設今天恢復的日期。可在設定恢復。")
                when (page) {
                    0 -> {
                        GoalPanel(c, today) { page = 2 }
                        Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(22.dp),
                             colors = CardDefaults.cardColors(containerColor = Color(0xFF152F50), contentColor = Color.White)) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text("第 ${week+1} 週", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                                    Text("${weekDays.first().date.short()} – ${weekDays.last().date.short()}", color = mint)
                                }
                                Meter("本週達標天數", weekDays.count { it.met }, weekDays.size, mint)
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    TextButton(enabled = week > 0, onClick = { selected = (week-1)*7 }) {
                                        Text("上週", color = if (week > 0) mint else Color.LightGray)
                                    }
                                    TextButton(onClick = { selected = focus }) { Text(if (ended) "最後一天" else "今天", color = Color.White) }
                                    TextButton(enabled = (week+1)*7 < plan.size, onClick = { selected = (week+1)*7 }) {
                                        Text("下週", color = if ((week+1)*7 < plan.size) mint else Color.LightGray)
                                    }
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                                    weekDays.forEach { d ->
                                        val picked = d.index == day.index
                                        val ink = if (picked) Color(0xFF152F50) else Color.White
                                        Surface(onClick = { selected = d.index }, modifier = Modifier.weight(1f),
                                            shape = RoundedCornerShape(12.dp), color = if (picked) mint else Color(0xFF254569)) {
                                            Column(Modifier.padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                                Text(d.date.weekday().last().toString(), color = ink, style = MaterialTheme.typography.bodySmall)
                                                Text(d.date.dayOfMonth.toString(), color = ink, fontWeight = FontWeight.Bold)
                                                Text(when { d.met -> "✓"; d.rows.isNotEmpty() -> "◐"; else -> "·" }, color = ink)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        Panel {
                            Text("${day.date.short()} ${day.date.weekday()}　·　第 ${day.index+1} 天", style = MaterialTheme.typography.titleMedium)
                            Meter("聽力  Part 2–4", day.heard, day.listen, Ink.Audio.color)
                            Meter("閱讀與造句  ·  含中翻英 ${day.sentences} 句", day.written, day.read, Ink.Grammar.color)
                            Text("為什麼這樣排？", fontWeight = FontWeight.Bold)
                            Text(day.reason + " 每完成一句中翻英可抵當天一題閱讀。", style = MaterialTheme.typography.bodyMedium)
                            if (day.date == today && c.paused == null && !day.met && day.date.toString() !in c.light) {
                                c.focus(today, day.heard < day.listen)?.let {
                                    Text(it.explanation + " 今天優先複習這個考點。", color = Ink.Reading.color,
                                        style = MaterialTheme.typography.bodyMedium)
                                }
                            }
                            if (day.date == today && c.paused == null) {
                                Button(onClick = { if (day.met) page = 1 else close() }, modifier = Modifier.fillMaxWidth()) {
                                    Text(if (day.met) "已達標，查看進度" else "回今日練習 · 還差 ${day.total-day.credited} 題")
                                }
                            }
                        }
                        Panel {
                            Text("階段 ${day.phase+1}　${phases[day.phase]}", color = Ink.Review.color, fontWeight = FontWeight.Bold)
                            Text(guidance[day.phase], style = MaterialTheme.typography.bodyMedium)
                            if (day.phase in 2..3) TextButton(onClick = sets) { Text("挑一組練習 ›") }
                        }
                    }
                    1 -> {
                        val done = elapsed.count { it.met }
                        val rows = elapsed.flatMap { it.rows }
                        StrengthPanel(c)
                        BasicsTrialPanel(c, today)
                        WritingProgress(c, today, vm)
                        Panel {
                            Text("整期進度", style = MaterialTheme.typography.titleMedium)
                            Text("${plan.first().date} 至 ${plan.last().date}", style = MaterialTheme.typography.bodySmall)
                            Meter("達標天數", done, c.days, Ink.Review.color)
                            Text("日程第 ${elapsed.size} 天　·　尚餘 ${c.days-elapsed.size} 天", style = MaterialTheme.typography.bodyMedium)
                            Text("已練 ${elapsed.count { it.rows.isNotEmpty() || it.sentences > 0 }} 天　共作答 ${rows.size} 題、造句 ${elapsed.sumOf { it.sentences }} 句", style = MaterialTheme.typography.bodyMedium)
                            Text("當天聽力與閱讀都達到題數才算達標。多做的題目會計入作答總數，不抵扣其他天。", style = MaterialTheme.typography.bodySmall)
                        }
                        Panel {
                            Text("最近兩週比較", style = MaterialTheme.typography.titleMedium)
                            val recent = c.week(today)
                            val previous = c.week(today.minusDays(7))
                            Text("近 7 天新題　" + recent.score(recent.fresh), color = Ink.Grammar.color)
                            Text("前 7 天新題　" + previous.score(previous.fresh))
                            Text("近 7 天重練　" + recent.score(recent.repeats))
                            Text(recent.change(previous), color = Ink.Review.color)
                            Text("以手機首次作答為新題，重練分開計算。", style = MaterialTheme.typography.bodySmall)
                            for (listening in listOf(true, false)) {
                                c.focus(today, listening)?.let {
                                    Text(it.explanation + " 下次可練「${it.skill}」。", style = MaterialTheme.typography.bodyMedium)
                                }
                            }
                        }
                        Panel {
                            Text("每週達標紀錄", style = MaterialTheme.typography.titleMedium)
                            var showFuture by rememberSaveable { mutableStateOf(false) }
                            val weeks = plan.chunked(7)
                            val started = weeks.count { it.first().date <= today }
                            weeks.take(if (showFuture) weeks.size else started).forEachIndexed { i, days ->
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    TextButton(onClick = { selected = days.first().index; page = 0 }) { Text("第 ${i+1} 週") }
                                    Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                        days.forEach { d ->
                                            val tone = when {
                                                d.met -> Ink.Review.color
                                                d.rows.isNotEmpty() -> Ink.Audio.color
                                                else -> MaterialTheme.colorScheme.outline.copy(alpha = .18f)
                                            }
                                            Box(Modifier.weight(1f).height(15.dp).background(tone, RoundedCornerShape(4.dp)))
                                        }
                                        if (days.size < 7) Spacer(Modifier.weight((7-days.size).toFloat()))
                                    }
                                    Text("${days.count { it.met }}/${days.size}")
                                }
                            }
                            if (started < weeks.size) TextButton(onClick = { showFuture = !showFuture }) {
                                Text(if (showFuture) "收合未來週次" else "展開後續 ${weeks.size-started} 週")
                            }
                            Text("綠色達標、紫色部分完成。點週次查看每天的紀錄。", style = MaterialTheme.typography.bodySmall)
                        }
                        for (n in listOf(7,30)) {
                            val recent = rows.filter { it.day >= today.minusDays(n-1L).toString() }
                            Panel {
                                Text("本期近 $n 天 · 答對題數", style = MaterialTheme.typography.titleMedium)
                                if (recent.isEmpty()) Text("交卷後就能看到答對題數。")
                                else {
                                    for (listening in listOf(true,false)) {
                                        val group = recent.filter { it.listening == listening }
                                        if (group.isNotEmpty()) Meter(if (listening) "聽力" else "閱讀", group.count { it.correct }, group.size,
                                            if (listening) Ink.Audio.color else Ink.Grammar.color)
                                    }
                                    Text("包含重練，排除已停用題目。目標 ${c.target} 分，這裡不推算考試分數。", style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                    else -> Column(verticalArrangement = Arrangement.spacedBy(14.dp)) { GoalSettings(c, vm, today); Panel {
                        var length by rememberSaveable(c.days) { mutableIntStateOf(c.days) }
                        var time by rememberSaveable(c.minutes) { mutableIntStateOf(c.minutes) }
                        Text("計畫長度", style = MaterialTheme.typography.titleMedium)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(30,60,90).forEach { n -> FilterChip(length==n, { length=n }, { Text("$n 天") }) }
                        }
                        Text("每天預計時間（分鐘）", style = MaterialTheme.typography.titleMedium)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf(5,10,15,20).forEach { n -> FilterChip(time==n, { time=n }, { Text("$n") }) }
                        }
                        val projected = c.resume(today).copy(days=length).calendar().last()
                        Text("保留開始日，預計到 $projected。調整時間不影響過去的達標紀錄。", style = MaterialTheme.typography.bodyMedium)
                        if (projected < today) Text("此週期已結束，套用後可重新開始。", color = Ink.Mistake.color)
                        Button(onClick = { vm.coach { it.adjust(length,time,today) }; page = 0 },
                               enabled = length != c.days || time != c.minutes) { Text("套用變更") }
                        HorizontalDivider()
                        OutlinedButton(onClick = { vm.coach {
                            when {
                                it.paused != null -> it.resume(today)
                                ended -> it.copy(start=today.toString(), breaks=emptyList(), pastTargets=emptyMap())
                                else -> it.copy(paused=today.toString())
                            }
                        } }) { Text(if (c.paused != null) "恢復並順延" else if (ended) "今天重新開始" else "暫停計畫") }
                    } }
                }
            }
        }
    }
}

@Composable
internal fun SkillRate.tone() = when (label) {
    "擅長" -> Ink.Review.color
    "加強" -> Ink.Reading.color
    else -> MaterialTheme.colorScheme.onSurfaceVariant
}

@Composable
private fun StrengthPanel(c: Coach) {
    var page by rememberSaveable { mutableIntStateOf(0) }
    val rates = when (page) {
        0 -> lessons.map { c.grammarRate(it.title) }
        1 -> c.writingRates()
        else -> c.testRates()
    }.sortedByDescending { it.priority }
    Panel {
        Text("強弱分析", style = MaterialTheme.typography.titleMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("文法","中翻英","多益").forEachIndexed { i,name ->
                FilterChip(selected = i==page, onClick = { page=i }, label={ Text(name) })
            }
        }
        Text(when(page) {
            0 -> "短課自測答對率。從「練習 → 造句與文法」可優先補弱。"
            1 -> "無提示答對／練習句數。排除待核對，使用提示表示仍需協助，不算答錯。"
            else -> "每題取第一次作答（重做答對不會蓋掉），排除已回報與停用題。"
        }, style = MaterialTheme.typography.bodyMedium)
        Text("每項最多取最近 12 筆。未滿 3 筆先累積，低於 60% 加強，達 80% 列為擅長。",
            style = MaterialTheme.typography.bodySmall)
        if (rates.none { it.n > 0 }) Text("完成練習後，這裡會顯示各考點的表現。")
        for (rate in rates.filter { it.n > 0 }) {
            val tone = rate.tone()
            Row {
                Text(rate.name, Modifier.weight(1f))
                Text(rate.summary, color = tone)
            }
            LinearProgressIndicator(progress = { rate.percent/100f }, color = tone,
                trackColor = tone.copy(alpha = .12f), modifier = Modifier.fillMaxWidth().height(6.dp))
        }
    }
}

@Composable
private fun GoalPanel(c: Coach, today: LocalDate, edit: () -> Unit) {
    val advice = remember(c, today) { c.goalAdvice(today) }
    Panel {
        Text(advice.headline, style = MaterialTheme.typography.titleMedium, color = Ink.Review.color)
        Text(advice.detail, style = MaterialTheme.typography.bodyMedium)
        Text("練習重點　" + advice.focus, style = MaterialTheme.typography.bodyMedium)
        c.shiftReason(today)?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Ink.Audio.color) }
        TextButton(onClick = edit) { Text(if (c.latestScore() == null) "填入成績或修改目標 ›" else "修改目標或更新成績 ›") }
    }
}

@Composable
private fun GoalSettings(c: Coach, vm: AppViewModel, today: LocalDate) {
    var target by rememberSaveable(c.target) { mutableStateOf(c.target.toString()) }
    val last = c.latestScore()
    var listening by rememberSaveable { mutableStateOf("") }
    var reading by rememberSaveable { mutableStateOf("") }
    var total by rememberSaveable { mutableStateOf("") }
    var source by rememberSaveable { mutableStateOf("official") }
    Panel {
        Text("目標分數", style = MaterialTheme.typography.titleMedium)
        val t = target.toIntOrNull()
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(target, { target = it.filter(Char::isDigit).take(3) }, Modifier.weight(1f), singleLine = true,
                label = { Text("10–990 分") }, isError = t == null || !validTotal(t),
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                    keyboardType = androidx.compose.ui.text.input.KeyboardType.Number))
            Button(enabled = t != null && validTotal(t) && t != c.target,
                   onClick = { vm.coach { it.withTarget(t!!, today) } }) { Text("儲存") }
        }
        Text("隨時可以改。改了以後，過去的達標紀錄維持原本的份量。", style = MaterialTheme.typography.bodySmall)
    }
    Panel {
        Text("目前成績", style = MaterialTheme.typography.titleMedium)
        Text(last?.let { "最近一次：${it.day}　總分 ${it.total}" +
                (if (it.listening != null) "（聽力 ${it.listening}、閱讀 ${it.reading}）" else "") +
                (if (it.source == "book") "・試題本模考" else "・官方成績") }
             ?: "還沒有成績。填入後，計畫會依聽力和閱讀的差距調整每天的題數。",
             style = MaterialTheme.typography.bodyMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(source == "official", { source = "official" }, { Text("官方成績") })
            FilterChip(source == "book", { source = "book" }, { Text("試題本模考") })
        }
        val number = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(listening, { listening = it.filter(Char::isDigit).take(3) }, Modifier.weight(1f),
                singleLine = true, label = { Text("聽力") }, keyboardOptions = number)
            OutlinedTextField(reading, { reading = it.filter(Char::isDigit).take(3) }, Modifier.weight(1f),
                singleLine = true, label = { Text("閱讀") }, keyboardOptions = number)
        }
        OutlinedTextField(total, { total = it.filter(Char::isDigit).take(3) }, Modifier.fillMaxWidth(), singleLine = true,
            label = { Text("總分（只知道總分時填這裡）") }, keyboardOptions = number)
        val l = listening.toIntOrNull()
        val r = reading.toIntOrNull()
        val sections = l != null && r != null && validSection(l) && validSection(r)
        val sum = if (sections) l!! + r!! else total.toIntOrNull()
        val ok = sum != null && validTotal(sum) && (listening.isBlank() && reading.isBlank() || sections)
        Text(when {
            listening.isNotBlank() || reading.isNotBlank() -> if (sections) "總分 $sum（聽力和閱讀各 5–495 分）" else "聽力和閱讀都要填，各 5–495 分"
            else -> "建議填聽力和閱讀兩個分數，計畫才知道哪一科比較弱。"
        }, style = MaterialTheme.typography.bodySmall)
        Button(enabled = ok, onClick = {
            vm.coach { it.withScore(ScoreRecord(today.toString(), sum!!, if (sections) l else null, if (sections) r else null, source), today) }
            listening = ""; reading = ""; total = ""
        }) { Text("記錄今天的成績") }
        Text("App 裡的正確率不能換算成多益分數，所以這裡只用你輸入的成績。", style = MaterialTheme.typography.bodySmall)
    }
}

/** 打基礎 trial week (#23): time per day, where the day stopped, and step 3's help level. */
@Composable
private fun BasicsTrialPanel(c: Coach, today: java.time.LocalDate) {
    val days = remember(c, today) { c.basicsTrial(today) }
    if (days.isEmpty() && c.studyFocus != StudyFocus.BASICS) return
    val fresh = remember(c) { c.freshSentences() }
    Panel {
        Text("打基礎試用 · 最近 7 天", style = MaterialTheme.typography.titleMedium)
        if (days.isEmpty()) Text("還沒有紀錄。做完今天的「聽一句」或「自己寫」就會出現。", style = MaterialTheme.typography.bodyMedium)
        days.forEach { d ->
            Row {
                Text(d.day.drop(5) + "　" + d.topic, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                Text("${d.seconds / 60} 分 ${d.seconds % 60} 秒", fontWeight = FontWeight.Bold)
            }
            Text(listOfNotNull(
                if (d.stuck.isEmpty()) "聽讀和造句都完成" else "停在：" + d.stuck.joinToString("、"),
                d.help?.let { "造句：$it" },
            ).joinToString("　·　"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(if (fresh.tried == 0) "新句第一次就寫對：累積中（隔兩天以上再寫同一個用法的新句，才算一次）"
             else "新句第一次就寫對：${fresh.solo} / ${fresh.tried}（無提示、隔兩天以上的新句）",
             style = MaterialTheme.typography.bodySmall)
    }
}
