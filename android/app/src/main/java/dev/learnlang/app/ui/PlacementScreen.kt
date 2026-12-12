package dev.learnlang.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.learnlang.app.data.Levels
import dev.learnlang.app.data.PlacementTest

@Composable
fun PlacementScreen(
    placement: AppViewModel.Placement,
    modifier: Modifier,
    onRetry: () -> Unit,
    onClose: () -> Unit,
    onFinish: (String) -> Unit,
) {
    when (placement) {
        AppViewModel.Placement.Loading -> Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
        is AppViewModel.Placement.Failed -> Column(
            modifier.fillMaxSize().padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(placement.message)
            Button(onClick = onRetry) { Text("再試一次") }
            TextButton(onClick = onClose) { Text("取消") }
        }
        is AppViewModel.Placement.Ready -> PlacementTestFlow(placement.test, modifier, onClose, onFinish)
    }
}

@Composable
private fun PlacementTestFlow(test: PlacementTest, modifier: Modifier, onClose: () -> Unit, onFinish: (String) -> Unit) {
    var started by remember { mutableStateOf(false) }
    val results = remember { mutableStateListOf<Pair<String, Boolean>>() }
    val items = test.items

    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        when {
            !started -> {
                Text("分級測驗", style = MaterialTheme.typography.headlineSmall)
                Text("共 ${items.size} 題，大約 3 分鐘。看英文單字，選出正確的中文意思。")
                Text("不認識就按「不認識」，不要用猜的，結果才準。單字會從簡單（A1）慢慢變難（C1）。",
                     style = MaterialTheme.typography.bodyMedium)
                Button(onClick = { started = true }, modifier = Modifier.fillMaxWidth()) { Text("開始") }
                TextButton(onClick = onClose) { Text("以後再說") }
            }
            results.size < items.size -> {
                val item = items[results.size]
                LinearProgressIndicator(progress = { results.size / items.size.toFloat() }, modifier = Modifier.fillMaxWidth())
                Text("第 ${results.size + 1} / ${items.size} 題", style = MaterialTheme.typography.labelMedium)
                Spacer(Modifier.height(8.dp))
                Text(item.word, fontSize = 34.sp, fontWeight = FontWeight.SemiBold)
                item.phonetic?.takeIf { it.isNotBlank() }?.let {
                    Text("/$it/", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(Modifier.height(8.dp))
                item.options.forEachIndexed { i, opt ->
                    OutlinedButton(onClick = { results.add(item.level to (i == item.answer)) }, modifier = Modifier.fillMaxWidth()) {
                        Text(opt)
                    }
                }
                TextButton(onClick = { results.add(item.level to false) }, modifier = Modifier.fillMaxWidth()) {
                    Text("不認識")
                }
            }
            else -> {
                val level = Levels.score(results, test.passMin)
                Text("你的級別", style = MaterialTheme.typography.titleMedium)
                Text(level, fontSize = 48.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                Text(Levels.descriptions[level] ?: "")
                Spacer(Modifier.height(4.dp))
                Levels.tested.forEach { lv ->
                    val n = results.count { it.first == lv }
                    val ok = results.count { it.first == lv && it.second }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(lv, Modifier.width(40.dp), fontWeight = FontWeight.Medium)
                        LinearProgressIndicator(progress = { if (n == 0) 0f else ok / n.toFloat() }, modifier = Modifier.weight(1f))
                        Text("  $ok / $n", style = MaterialTheme.typography.bodySmall)
                    }
                }
                Text("之後出題會以 $level 和高一級的單字為主。級別隨時可以在設定裡改，或重新測驗。",
                     style = MaterialTheme.typography.bodySmall)
                Button(onClick = { onFinish(level) }, modifier = Modifier.fillMaxWidth()) { Text("完成") }
            }
        }
    }
}
