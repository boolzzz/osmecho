package com.boolzzz.osmecho.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.PlaylistAdd
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.boolzzz.osmecho.data.db.VideoWordItem
import com.boolzzz.osmecho.data.db.WordStatus
import com.boolzzz.osmecho.data.repo.OsmechoRepository
import com.boolzzz.osmecho.ui.components.WordDetailBottomSheet
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VideoVocabScreen(
    videoId: Long,
    repository: OsmechoRepository,
    onBack: () -> Unit,
    onStartListening: (Long) -> Unit
) {
    val scope = rememberCoroutineScope()
    val video by repository.observeVideo(videoId).collectAsState(initial = null)
    val rawWords by repository.observeVideoWords(videoId).collectAsState(initial = emptyList())
    val groups by repository.groupsFlow.collectAsState(initial = emptyList())

    var hideKnown by remember { mutableStateOf(true) }
    var filterStatus by remember { mutableStateOf<Int?>(null) }
    var searchQuery by remember { mutableStateOf("") }

    val selectedLemmas = remember { mutableStateListOf<String>() }
    var activeDetailWord by remember { mutableStateOf<VideoWordItem?>(null) }
    var showAddToGroupDialog by remember { mutableStateOf(false) }
    var newGroupName by remember { mutableStateOf("") }

    val filteredWords = remember(rawWords, hideKnown, filterStatus, searchQuery) {
        rawWords.filter { item ->
            val passHide = if (hideKnown && filterStatus == null) item.status != WordStatus.KNOWN else true
            val passStatus = filterStatus == null || item.status == filterStatus
            val passQuery = searchQuery.isBlank() || item.lemma.contains(searchQuery.trim(), ignoreCase = true)
            passHide && passStatus && passQuery
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("学前高频词", fontWeight = FontWeight.Bold)
                        Text(
                            text = video?.title ?: "加载中...",
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    FilledTonalButton(
                        onClick = { onStartListening(videoId) },
                        modifier = Modifier.padding(end = 8.dp)
                    ) {
                        Icon(Icons.Default.Headphones, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("去精听")
                    }
                }
            )
        },
        bottomBar = {
            if (selectedLemmas.isNotEmpty()) {
                Surface(tonalElevation = 6.dp, shadowElevation = 8.dp) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "已选 ${selectedLemmas.size} 词",
                            style = MaterialTheme.typography.labelLarge,
                            modifier = Modifier.weight(1f)
                        )
                        FilledTonalButton(
                            onClick = {
                                val toMark = selectedLemmas.toList()
                                selectedLemmas.clear()
                                scope.launch {
                                    toMark.forEach { repository.setWordStatus(it, WordStatus.KNOWN) }
                                }
                            }
                        ) {
                            Icon(Icons.Default.CheckCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("标为已掌握")
                        }
                        Button(onClick = { showAddToGroupDialog = true }) {
                            Icon(Icons.Default.PlaylistAdd, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("加入分组")
                        }
                    }
                }
            }
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            // Search & Filter controls
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text("搜索本视频出现的词...") },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FilterChip(
                        selected = hideKnown && filterStatus == null,
                        onClick = {
                            hideKnown = !hideKnown
                            filterStatus = null
                        },
                        label = { Text("隐藏已掌握") }
                    )
                    FilterChip(
                        selected = filterStatus == WordStatus.NEW,
                        onClick = {
                            filterStatus = if (filterStatus == WordStatus.NEW) null else WordStatus.NEW
                        },
                        label = { Text("生词") }
                    )
                    FilterChip(
                        selected = filterStatus == WordStatus.LEARNING,
                        onClick = {
                            filterStatus = if (filterStatus == WordStatus.LEARNING) null else WordStatus.LEARNING
                        },
                        label = { Text("学习中") }
                    )
                    FilterChip(
                        selected = filterStatus == WordStatus.KNOWN,
                        onClick = {
                            filterStatus = if (filterStatus == WordStatus.KNOWN) null else WordStatus.KNOWN
                        },
                        label = { Text("已掌握") }
                    )
                }
            }

            if (filteredWords.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(32.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = if (rawWords.isEmpty()) "该视频暂无字幕词汇，请先进入播放器进行 AI 语音转字幕。"
                        else "当前筛选条件下没有词汇（可取消「隐藏已掌握」查看全部）",
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                LazyColumn(
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(filteredWords, key = { it.lemma }) { item ->
                        val isSelected = item.lemma in selectedLemmas
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { activeDetailWord = item }
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 10.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Checkbox(
                                    checked = isSelected,
                                    onCheckedChange = { checked ->
                                        if (checked) selectedLemmas.add(item.lemma)
                                        else selectedLemmas.remove(item.lemma)
                                    }
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Text(
                                            text = item.lemma,
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Badge(containerColor = MaterialTheme.colorScheme.primaryContainer) {
                                            Text(
                                                "×${item.frequency}",
                                                color = MaterialTheme.colorScheme.onPrimaryContainer
                                            )
                                        }
                                        Text(
                                            text = WordStatus.label(item.status),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = when (item.status) {
                                                WordStatus.KNOWN -> MaterialTheme.colorScheme.secondary
                                                WordStatus.LEARNING -> MaterialTheme.colorScheme.tertiary
                                                else -> MaterialTheme.colorScheme.primary
                                            }
                                        )
                                    }
                                    if (item.shortDefEn.isNotBlank()) {
                                        Text(
                                            text = item.shortDefEn,
                                            style = MaterialTheme.typography.bodySmall,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    } else if (item.firstContextSentence.isNotBlank()) {
                                        Text(
                                            text = item.firstContextSentence,
                                            style = MaterialTheme.typography.bodySmall,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                                IconButton(
                                    onClick = { scope.launch { repository.speakWord(item.lemma) } }
                                ) {
                                    Icon(Icons.Default.VolumeUp, contentDescription = "读单词")
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    activeDetailWord?.let { item ->
        WordDetailBottomSheet(
            lemma = item.lemma,
            contextSentence = item.firstContextSentence,
            repository = repository,
            onDismiss = { activeDetailWord = null }
        )
    }

    if (showAddToGroupDialog) {
        AlertDialog(
            onDismissRequest = { showAddToGroupDialog = false },
            title = { Text("将 ${selectedLemmas.size} 个词加入分组") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    groups.forEach { group ->
                        FilledTonalButton(
                            onClick = {
                                val list = selectedLemmas.toList()
                                selectedLemmas.clear()
                                showAddToGroupDialog = false
                                scope.launch { repository.addWordsToGroup(group.id, list) }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("${group.name} (${group.wordCount} 词)")
                        }
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        OutlinedTextField(
                            value = newGroupName,
                            onValueChange = { newGroupName = it },
                            label = { Text("或直接新建分组") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(
                            onClick = {
                                val name = newGroupName.trim()
                                if (name.isNotBlank()) {
                                    val list = selectedLemmas.toList()
                                    selectedLemmas.clear()
                                    newGroupName = ""
                                    showAddToGroupDialog = false
                                    scope.launch {
                                        val gid = repository.createGroup(name)
                                        repository.addWordsToGroup(gid, list)
                                    }
                                }
                            }
                        ) {
                            Icon(Icons.Default.Add, contentDescription = "新建并加入")
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { showAddToGroupDialog = false }) { Text("关闭") }
            }
        )
    }
}
