package com.boolzzz.osmecho.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.boolzzz.osmecho.data.db.*
import com.boolzzz.osmecho.data.repo.OsmechoRepository
import kotlinx.coroutines.launch


@Composable
fun Paper(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Surface(modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
    }
}

@Composable
fun PackButton(repo: OsmechoRepository, id: String, label: String, contexts: Map<String, String>) {
    val jobs by repo.packs.progress.collectAsState()
    val task = jobs[id]
    if (task?.running != true) {
        FilledTonalButton(onClick = { repo.packs.start(id, contexts) }, enabled = contexts.isNotEmpty(),
            modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.Default.Download, null, Modifier.size(19.dp))
            Spacer(Modifier.width(8.dp))
            Text(label)
        }
    }
    if (task != null) {
        Paper {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(task.message, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                TextButton(onClick = { if (task.running) repo.packs.cancel(id) else repo.packs.dismiss(id) }) {
                    Text(if (task.running) "取消" else "关闭")
                }
            }
            if (task.running) {
                LinearProgressIndicator(progress = { (task.definitions + task.words + task.readings) / (3f * task.total) },
                    modifier = Modifier.fillMaxWidth())
                Text("英英释义 ${task.definitions}/${task.total} · 单词发音 ${task.words}/${task.total} · 解释朗读 ${task.readings}/${task.total}",
                    style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
fun ActionStrip(content: @Composable RowScope.() -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically, content = content)
}