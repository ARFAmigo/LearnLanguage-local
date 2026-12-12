package dev.learnlang.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.learnlang.app.data.AppState
import dev.learnlang.app.data.Part5Stock
import dev.learnlang.app.data.Repository
import dev.learnlang.app.data.StockCount
import java.time.OffsetDateTime
import java.time.ZoneId

private val CAP_CHOICES = listOf(300 to "300 題", 1000 to "1000 題", 2000 to "2000 題", 0 to "不限")

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun StockScreen(state: AppState, modifier: Modifier, onSetCap: (Int) -> Unit, onSetPart5Cap: (Int) -> Unit) {
    val st = state.stock
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
           verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("題庫", style = MaterialTheme.typography.headlineSmall)
        Text("Mac 每晚 02:00–06:30 用本機 AI 自動出題，把「還沒做的題目」補到上限就停；" +
             "你做掉幾題，隔天晚上就補回幾題。",
             style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

        if (st == null) {
            Text("還沒有資料，同步一次後就會出現。")
            return@Column
        }

        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("短文題包：還沒做的題目", style = MaterialTheme.typography.labelLarge)
                Row(verticalAlignment = Alignment.Bottom) {
                    Text("${st.unanswered}", fontSize = 36.sp, fontWeight = FontWeight.Bold,
                         color = MaterialTheme.colorScheme.primary)
                    Text(if (st.cap == 0) "  題（不限）" else "  / ${st.cap} 題",
                         style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(bottom = 6.dp))
                }
                if (st.cap > 0) {
                    LinearProgressIndicator(progress = { (st.unanswered / st.cap.toFloat()).coerceIn(0f, 1f) },
                                            modifier = Modifier.fillMaxWidth())
                    Text(if (st.unanswered >= st.cap) "已到上限，今晚只會補關係字。"
                         else "還差 ${st.cap - st.unanswered} 題到上限。",
                         style = MaterialTheme.typography.bodySmall)
                }
                Text("全部 ${st.total} 題・已做 ${st.answered} 題" +
                     (if (st.answered > 0) "・第一次就答對 ${percent(st.correct, st.answered)}" else ""),
                     style = MaterialTheme.typography.bodyMedium)
                Text("手機上保留 ${Repository.unfinishedPacks(state)} 組沒做完的題包（最多 ${Repository.KEEP_UNFINISHED} 組），" +
                     "做完會自動從 Mac 補。", style = MaterialTheme.typography.bodySmall)
            }
        }

        Text("上限（還沒做的題目）", style = MaterialTheme.typography.titleSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CAP_CHOICES.forEach { (cap, label) ->
                FilterChip(selected = st.cap == cap, onClick = { onSetCap(cap) }, label = { Text(label) })
            }
        }
        Text("題目只是文字，2000 題也只有約 3 MB，不影響本機 AI 的記憶體或速度。",
             style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

        HorizontalDivider()
        val p5 = st.part5 ?: Part5Stock()
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Part 5 單句填空（另外計算）", style = MaterialTheme.typography.labelLarge)
                Row(verticalAlignment = Alignment.Bottom) {
                    Text("${p5.unanswered}", fontSize = 32.sp, fontWeight = FontWeight.Bold,
                         color = MaterialTheme.colorScheme.primary)
                    Text("  / ${p5.cap} 題還沒做", style = MaterialTheme.typography.titleMedium,
                         modifier = Modifier.padding(bottom = 5.dp))
                }
                LinearProgressIndicator(progress = { (p5.unanswered / p5.cap.coerceAtLeast(1).toFloat()).coerceIn(0f, 1f) },
                                        modifier = Modifier.fillMaxWidth())
                Text("全部 ${p5.total} 題・已做 ${p5.answered} 題" +
                     (if (p5.answered > 0) "・答對 ${percent(p5.correct, p5.answered)}" else ""),
                     style = MaterialTheme.typography.bodyMedium)
                Text("手機上保留 ${Repository.unansweredPart5(state)} 題（最多 ${Repository.KEEP_PART5} 題）。" +
                     "每晚先出 Part 5，再出短文題包。", style = MaterialTheme.typography.bodySmall)
            }
        }
        Text("Part 5 上限", style = MaterialTheme.typography.titleSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(100, 300, 500, 1000).forEach { cap ->
                FilterChip(selected = p5.cap == cap, onClick = { onSetPart5Cap(cap) }, label = { Text("$cap 題") })
            }
        }
        p5.byKind.forEach { CountRow(it) }

        HorizontalDivider()
        Text("短文題包・依題型", style = MaterialTheme.typography.titleSmall)
        st.byType.forEach { CountRow(it) }

        if (st.byLevel.isNotEmpty()) {
            Text("依難度", style = MaterialTheme.typography.titleSmall)
            st.byLevel.forEach { CountRow(it) }
        }

        if (st.recentRuns.isNotEmpty()) {
            HorizontalDivider()
            Text("最近的出題紀錄", style = MaterialTheme.typography.titleSmall)
            st.recentRuns.forEach { r ->
                Text("${localTime(r.startedAt)}　" + (if (r.part5 > 0) "Part 5 ${r.part5} 題、" else "") +
                     "題包 ${r.produced} 組、退件 ${r.rejected} 組" +
                     (if (r.relations > 0) "、關係字 ${r.relations} 個" else "") + "（${"%.0f".format(r.minutes)} 分鐘）",
                     style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun CountRow(c: StockCount) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(c.label, Modifier.width(150.dp), style = MaterialTheme.typography.bodyMedium)
        Column(Modifier.weight(1f)) {
            Text("還沒做 ${c.unanswered}・已做 ${c.answered}" +
                 (if (c.answered > 0) "・答對 ${percent(c.correct, c.answered)}" else ""),
                 style = MaterialTheme.typography.bodySmall)
        }
    }
}

private fun percent(a: Int, b: Int) = if (b == 0) "-" else "${a * 100 / b}%"

private fun localTime(iso: String): String = runCatching {
    val t = OffsetDateTime.parse(iso).atZoneSameInstant(ZoneId.systemDefault())
    "%d/%d %02d:%02d".format(t.monthValue, t.dayOfMonth, t.hour, t.minute)
}.getOrDefault(iso)
