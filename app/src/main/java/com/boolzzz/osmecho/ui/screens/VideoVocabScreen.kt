package com.boolzzz.osmecho.ui.screens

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

import androidx.compose.material.icons.automirrored.filled.ArrowBack
import com.boolzzz.osmecho.ui.LocalClip
import com.boolzzz.osmecho.ui.components.*

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun VideoVocabScreen(videoId: Long, repository: OsmechoRepository, onBack: () -> Unit,
    onStartListening: (Long) -> Unit) {
    val scope = rememberCoroutineScope()
    val host = remember { SnackbarHostState() }
    val jump = LocalClip.current
    val video by remember(videoId) { repository.observeVideo(videoId) }.collectAsState(null)
    val words by remember(videoId) { repository.observeVideoWords(videoId) }.collectAsState(emptyList())
    val groups by repository.groupsFlow.collectAsState(emptyList())
    var chosen by remember { mutableStateOf(emptySet<String>()) }
    var filter by remember { mutableIntStateOf(0) }
    var descending by remember { mutableStateOf(true) }
    var detail by remember { mutableStateOf<VideoWordItem?>(null) }
    var picking by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf<String?>(null) }
    val contexts = remember(words) { words.associate { it.lemma to it.firstContextSentence } }
    val fresh = remember(words) { words.filter { it.status == WordStatus.NEW } }
    val shown = remember(words, filter, descending) {
        val rows = when (filter) {
            0 -> fresh
            1 -> words.filter { it.status == WordStatus.LEARNING }
            2 -> words.filterNot { it.hasAiExplanation }
            else -> words
        }
        if (descending) rows else rows.asReversed()
    }
    val colors = MaterialTheme.colorScheme
    Scaffold(snackbarHost = { SnackbarHost(host) }, topBar = {
        TopAppBar(title = { Text(video?.title ?: "预习词表", maxLines = 1, overflow = TextOverflow.Ellipsis) },
            navigationIcon = { IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") } },
            actions = { TextButton({ onStartListening(videoId) }) { Text("精听") } })
    }, bottomBar = {
        if (chosen.isNotEmpty() || progress != null) Surface(color = colors.surface, shadowElevation = 4.dp) {
            Column(Modifier.navigationBarsPadding().padding(horizontal = 12.dp)) {
                progress?.let { Text(it, Modifier.padding(12.dp)) }
                if (chosen.isNotEmpty()) ActionStrip {
                    TextButton({ chosen = emptySet() }) { Text("取消 ${chosen.size}") }
                    FilledTonalButton(onClick = {
                        val before = words.filter { it.lemma in chosen }.groupBy { it.status }
                        val keys = chosen.toList()
                        chosen = emptySet()
                        scope.launch {
                            repository.setWordStatuses(keys, WordStatus.KNOWN)
                            if (host.showSnackbar("已掌握 ${keys.size} 词", "撤销", duration = SnackbarDuration.Short)
                                == SnackbarResult.ActionPerformed) {
                                before.forEach { (status, items) -> repository.setWordStatuses(items.map { it.lemma }, status) }
                            }
                        }
                    }) { Text("已掌握") }
                    OutlinedButton({ picking = true }) { Text("加入分组") }
                    Button(enabled = progress == null, onClick = {
                        val keys = chosen.toList()
                        chosen = emptySet()
                        scope.launch {
                            progress = "准备词解…"
                            val result = repository.generateBatchExplanations(keys, contexts) {
                                progress = "英英词解  ${it.completed} / ${it.total}"
                            }
                            progress = null
                            host.showSnackbar(result.fold({ "已新增 $it 条词解" }, { it.message ?: "生成失败" }))
                        }
                    }) { Text("生成英英词解") }
                }
            }
        }
    }) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 24.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            item {
                Text("已掌握 ${words.count { it.status == WordStatus.KNOWN }}    学习中 ${words.count { it.status == WordStatus.LEARNING }}    生词 ${fresh.size}",
                    color = colors.primary, style = MaterialTheme.typography.titleMedium)
            }
            item { PackButton(repository, "video:$videoId", "一键下载离线学习包", contexts) }
            stickyHeader {
                Column(Modifier.fillMaxWidth().background(colors.background)) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        item { AssistChip({ descending = !descending }, { Text(if (descending) "频次 ↓" else "频次 ↑") }) }
                        itemsIndexed(listOf("生词", "学习中", "未生成词解", "全部")) { i, name ->
                            FilterChip(filter == i, { filter = i }, label = { Text(name) })
                        }
                    }
                    ActionStrip {
                        Text("高频生词", style = MaterialTheme.typography.labelLarge)
                        listOf(10, 20, 50).forEach { n ->
                            TextButton(enabled = fresh.isNotEmpty(), onClick = {
                                filter = 0
                                descending = true
                                chosen = fresh.take(n).map { it.lemma }.toSet()
                            }) { Text("前 $n") }
                        }
                    }
                }
            }
            if (shown.isEmpty()) item { Text("当前筛选下没有单词", color = colors.onSurfaceVariant) }
            items(shown, key = { it.lemma }) { w ->
                Paper(Modifier.clickable { detail = w }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(w.lemma in chosen, { checked ->
                            chosen = if (checked) chosen + w.lemma else chosen - w.lemma
                        })
                        Column(Modifier.weight(1f)) {
                            Text(w.lemma, style = MaterialTheme.typography.titleLarge)
                            if (w.phonetic.isNotBlank()) Text(w.phonetic, color = colors.onSurfaceVariant)
                        }
                        Text("${w.frequency} 次 · ${WordStatus.label(w.status)}", style = MaterialTheme.typography.labelMedium, color = colors.primary)
                        IconButton({ scope.launch { repository.speakWord(w.lemma) } }) { Icon(Icons.Default.VolumeUp, "发音") }
                    }
                    if (w.shortDefEn.isNotBlank()) Text(w.shortDefEn)
                    if (w.firstContextSentence.isNotBlank()) Text("▶  ${formatDuration(w.firstStartMs)}  ${w.firstContextSentence}",
                        Modifier.fillMaxWidth().clickable { jump(videoId, w.firstStartMs) }.padding(vertical = 6.dp),
                        style = MaterialTheme.typography.bodyMedium, color = colors.primary)
                }
            }
        }
    }
    detail?.let { w -> WordDetailBottomSheet(w.lemma, w.firstContextSentence, repository) { detail = null } }
    if (picking) {
        var name by remember { mutableStateOf("") }
        fun add(id: Long?) {
            picking = false
            val keys = chosen.toList()
            scope.launch {
                repository.addWordsToGroup(id ?: repository.createGroup(name), keys)
                chosen = emptySet()
                host.showSnackbar("已加入 ${keys.size} 个单词")
            }
        }
        AlertDialog(onDismissRequest = { picking = false }, title = { Text("加入词单") }, text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                groups.forEach { g -> TextButton({ add(g.id) }) { Text(g.name) } }
                OutlinedTextField(name, { name = it }, label = { Text("新词单名称") }, singleLine = true)
            }
        }, confirmButton = { TextButton({ add(null) }, enabled = name.isNotBlank()) { Text("新建并加入") } })
    }
}