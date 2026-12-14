package dev.learnlang.app.ui

import androidx.compose.foundation.Canvas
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
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.learnlang.app.data.*
import java.time.OffsetDateTime
import java.time.ZoneId

private val mint = Color(0xFF78E4C7)
private val lavender = Color(0xFFC4B4FF)

@Composable
fun StockScreen(state: AppState, modifier: Modifier, onRequestPacks: () -> Unit, onSetCap: (Int) -> Unit,
                onSetPart5Cap: (Int) -> Unit, launch: (Shelf) -> Unit) {
    val context = LocalContext.current
    val sets = remember { readSets(context.assets.open("sets.txt").bufferedReader().use { it.readLines() }) }
    val shelves = remember(state) { state.inventory(sets, tracks.size) }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    Column(modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Row(Modifier.fillMaxWidth().padding(vertical = 10.dp)
            .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(16.dp)).padding(4.dp)) {
            listOf("我的題庫","出題紀錄","管理").forEachIndexed { i, title ->
                Surface(onClick = { tab = i }, modifier = Modifier.weight(1f), shape = RoundedCornerShape(13.dp),
                    color = if (tab == i) MaterialTheme.colorScheme.primary else Color.Transparent) {
                    Box(Modifier.heightIn(min=44.dp), contentAlignment = Alignment.Center) {
                        Text(title, style = MaterialTheme.typography.labelLarge,
                            color = if (tab == i) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        key(tab) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom=24.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)) {
                when(tab) {
                    0 -> {
                        InventoryHeader(shelves)
                        for (listening in listOf(true,false)) {
                            val group = shelves.filter { (it.part < 5) == listening }
                            val ink = if (listening) Ink.Audio.color else Ink.Review.color
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(if (listening) "聽力" else "閱讀", Modifier.weight(1f),
                                    style = MaterialTheme.typography.titleMedium, color = ink)
                                Text("未做 / 全部", style = MaterialTheme.typography.bodySmall)
                            }
                            Surface(shape = RoundedCornerShape(20.dp)) {
                                Column {
                                    group.forEachIndexed { i, shelf ->
                                        if (i > 0) HorizontalDivider(Modifier.padding(horizontal=16.dp), color = ink.copy(alpha=.12f))
                                        Surface(onClick = { launch(shelf) }, enabled = shelf.total > 0) {
                                            Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                                Box(Modifier.size(42.dp).background(ink.copy(alpha=.12f), RoundedCornerShape(12.dp)),
                                                    contentAlignment = Alignment.Center) {
                                                    Text(if (shelf.part == 8) "文" else "P${shelf.part}",color=ink,fontWeight=FontWeight.Bold)
                                                }
                                                Column(Modifier.weight(1f)) {
                                                    Text(shelf.title, fontWeight=FontWeight.SemiBold, style=MaterialTheme.typography.bodyMedium)
                                                    if (shelf.total == 0) Text("尚無題目", style=MaterialTheme.typography.bodySmall)
                                                    else if (shelf.remaining == 0) Text("已完成 · 可重練",color=ink,style=MaterialTheme.typography.bodySmall)
                                                    else if (shelf.remaining <= 3) Text("剩最後幾題",color=Ink.Reading.color,style=MaterialTheme.typography.bodySmall)
                                                }
                                                Text("${shelf.remaining} / ${shelf.total}", fontWeight = FontWeight.Bold, color=ink)
                                                if (shelf.total > 0) Text("›", color=ink, fontSize=24.sp)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        Text("只計手機可離線使用的題目。綜合短文另列，重練不會重複計數。",style=MaterialTheme.typography.bodySmall)
                    }
                    1 -> Production(state, onRequestPacks)
                    else -> Limits(state.stock, onSetCap, onSetPart5Cap)
                }
            }
        }
    }
}

@Composable
private fun InventoryHeader(rows: List<Shelf>) {
    val listening = rows.filter { it.part < 5 }.sumOf { it.remaining }
    val fresh = rows.sumOf { it.remaining }
    val total = rows.sumOf { it.total }
    val arc = if (fresh == 0) 0f else 360f * listening / fresh
    Surface(color=Color(0xFF152F50), contentColor=Color.White, shape=RoundedCornerShape(22.dp)) {
        Row(Modifier.fillMaxWidth().padding(20.dp), verticalAlignment=Alignment.CenterVertically,
            horizontalArrangement=Arrangement.spacedBy(16.dp)) {
            Column(Modifier.weight(1f), verticalArrangement=Arrangement.spacedBy(6.dp)) {
                Text("離線可練 · 未做",style=MaterialTheme.typography.labelLarge)
                Text("$fresh 題",fontWeight=FontWeight.Bold,fontSize=34.sp,lineHeight=42.sp)
                Text("聽力  $listening",color=lavender,fontWeight=FontWeight.Bold)
                Text("閱讀  ${fresh-listening}",color=mint,fontWeight=FontWeight.Bold)
            }
            Box(Modifier.size(112.dp),contentAlignment=Alignment.Center) {
                Canvas(Modifier.fillMaxSize().padding(6.dp)) {
                    val stroke = Stroke(width=10.dp.toPx())
                    drawCircle(Color(0xFF3A5471),style=stroke)
                    if (fresh>0) {
                        drawArc(lavender,-90f,arc,false,style=stroke)
                        drawArc(mint,arc-90f,360f-arc,false,style=stroke)
                    }
                }
                Column(horizontalAlignment=Alignment.CenterHorizontally) {
                    Text("總題數",style=MaterialTheme.typography.bodySmall)
                    Text("$total",fontWeight=FontWeight.Bold,fontSize=23.sp)
                }
            }
        }
    }
}

@Composable
private fun Block(title: String, content: @Composable ColumnScope.()->Unit) {
    Surface(Modifier.fillMaxWidth(),shape=RoundedCornerShape(18.dp)) {
        Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(10.dp)) {
            Text(title,style=MaterialTheme.typography.titleMedium)
            content()
        }
    }
}

@Composable
private fun Production(state: AppState, request: () -> Unit) {
    val q = state.coach.quality
    Block("審核進度") {
        if (q.isEmpty()) Text("同步後可查看 Mac 產生的題目。")
        else {
            Text("近 24 小時發布 ${q["dayReleased"] ?: 0} 組",color=Ink.Review.color,fontWeight=FontWeight.Bold)
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
                listOf(Triple("待審","pending",Ink.Reading),Triple("累計發布","published",Ink.Review),
                    Triple("審核退件","rejected",Ink.Mistake)).forEach { (label,key,tone) ->
                    Column {
                        Text("${q[key] ?: 0}",color=tone.color,fontWeight=FontWeight.Bold,fontSize=26.sp)
                        Text(label, style=MaterialTheme.typography.bodySmall)
                    }
                }
            }
            Text("今日補充題試出 ${q["tried"]} 組，其中格式或生成失敗 ${q["failed"]} 組、盲解失敗 ${q["blind"]} 組。",
                style=MaterialTheme.typography.bodySmall)
        }
    }
    Block("補充題組下載") {
        val items = state.coach.exercises
        Text("自編 ${items.count { it.source == "editorial" }} 組　AI 審核通過 ${items.count { it.source.startsWith("qwen") }} 組")
        items.takeLast(4).reversed().forEach {
            Text("Part ${it.part}　${it.title} · ${it.questions.size} 題",style=MaterialTheme.typography.bodyMedium)
        }
    }
    Block("夜間批次") { GenerationCard(state, request) }
    state.stock?.recentRuns?.takeIf { it.isNotEmpty() }?.let { runs ->
        Block("最近生成的草稿") {
            runs.forEach { r ->
                Text(localTime(r.startedAt) + "　·　${r.minutes.toInt()} 分鐘",fontWeight=FontWeight.Bold)
                Text("Part 5 ${r.part5} 題、短文 ${r.produced} 組、短文退件 ${r.rejected} 組、關係字 ${r.relations} 個",
                    style=MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Limits(st: StockStats?, change: (Int)->Unit, change5: (Int)->Unit) {
    if (st == null) { Text("連上 Mac 同步一次後即可調整。"); return }
    val p = st.part5 ?: Part5Stock()
    Text("Mac 未做題數上限",style=MaterialTheme.typography.titleMedium)
    Text("待審草稿也會預留空間。降低上限只會暫停補題，已下載的題目會保留。題目是文字，容量不是問題；真正的限制是每晚能出多少題和審題時間。",style=MaterialTheme.typography.bodyMedium)
    for (is5 in listOf(true,false)) {
        val cap = if (is5) p.cap else st.cap
        val choices = if (is5) listOf(100,300,1000,3000,5000,0) else listOf(300,1000,3000,5000,0)
        val counts = if (is5) p.byKind else st.byType + st.byLevel
        Block(if (is5) "Part 5 單句填空" else "綜合短文") {
            Text("未做 ${if (is5) p.unanswered else st.unanswered} 題　·　已做 ${if (is5) p.answered else st.answered} 題")
            FlowRow(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                choices.forEach { n ->
                    FilterChip(selected=cap==n,onClick={ if(is5) change5(n) else change(n) },
                        label={ Text(if(n==0) "不限" else "$n") })
                }
            }
            var detail by rememberSaveable { mutableStateOf(false) }
            TextButton(onClick={ detail = !detail }) { Text(if(detail) "收合" else "查看分類與正確率") }
            if(detail) counts.filter { it.total > 0 }.forEach { c ->
                Text("${c.label}　未做 ${c.unanswered} · 已做 ${c.answered}" +
                    if (c.answered > 0) " · 答對 ${c.correct*100/c.answered}%" else "",style=MaterialTheme.typography.bodySmall)
            }
        }
    }
}

private fun localTime(iso: String): String = runCatching {
    val t = OffsetDateTime.parse(iso).atZoneSameInstant(ZoneId.systemDefault())
    "%d/%d %02d:%02d".format(t.monthValue, t.dayOfMonth, t.hour, t.minute)
}.getOrDefault(iso)
