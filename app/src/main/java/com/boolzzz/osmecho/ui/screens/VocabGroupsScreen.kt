package com.boolzzz.osmecho.ui.screens

import androidx.compose.foundation.clickable
import androidx.activity.compose.BackHandler
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.CardDefaults
import androidx.compose.foundation.BorderStroke
import com.boolzzz.osmecho.player.PlayerController
import com.boolzzz.osmecho.ui.components.PackButton
import com.boolzzz.osmecho.ui.components.ManualWordButton
import com.boolzzz.osmecho.ui.components.ExamBadges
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Style
import androidx.compose.material.icons.filled.ViewList
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.boolzzz.osmecho.data.db.GroupWithCount
import com.boolzzz.osmecho.data.db.WordEntity
import com.boolzzz.osmecho.data.db.WordStatus
import com.boolzzz.osmecho.data.repo.OsmechoRepository
import com.boolzzz.osmecho.ui.components.WordDetailBottomSheet
import com.boolzzz.osmecho.ui.components.WordStudyCardContent
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VocabGroupsScreen(repository: OsmechoRepository, control: PlayerController, showListening: () -> Unit) {
    val scope = rememberCoroutineScope()
    val groups by repository.groupsFlow.collectAsState(initial = emptyList())
    val allWords by repository.allWordsFlow.collectAsState(initial = emptyList())

    val session by control.vocab.active.collectAsState()
    val state by control.state.collectAsState()
    var renaming by remember { mutableStateOf<GroupWithCount?>(null) }
    var selectedId by rememberSaveable { mutableStateOf<Long?>(null) }
    val selectedGroup = groups.firstOrNull { it.id == selectedId }
    var showCreateDialog by remember { mutableStateOf(false) }
    var newGroupName by remember { mutableStateOf("") }
    var newGroupDesc by remember { mutableStateOf("") }
    var groupToDelete by remember { mutableStateOf<GroupWithCount?>(null) }

    val knownTotal = remember(allWords) { allWords.count { it.status == WordStatus.KNOWN } }
    val learningTotal = remember(allWords) { allWords.count { it.status == WordStatus.LEARNING } }

    if (selectedGroup != null) {
        GroupStudyScreen(
            group = selectedGroup,
            control = control,
            showListening = showListening,
            repository = repository,
            onBack = {
                repository.tts.stopSpeaking()
                selectedId = null
            }
        )
        return
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("学习词单", fontWeight = FontWeight.Bold)
                        Text(
                            "全局已掌握 $knownTotal 词 · 学习中 $learningTotal 词",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                actions = { ManualWordButton(repository) }
            )
        },
        floatingActionButton = {
            FloatingActionButton(onClick = { showCreateDialog = true }) {
                Icon(Icons.Default.Add, contentDescription = "新建分组")
            }
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            session?.let { listening ->
                item {
                    FilledTonalButton(showListening, Modifier.fillMaxWidth()) {
                        Text("返回听词  ·  ${listening.words[listening.index].lemma}")
                    }
                }
            }
            state.error?.let { message -> item { Text(message, color = MaterialTheme.colorScheme.error) } }
            items(groups, key = { it.id }) { group ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { selectedId = group.id }
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Default.Folder,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(30.dp)
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = group.name,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            if (group.description.isNotBlank()) {
                                Text(
                                    text = group.description,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        Text(
                            text = "${group.wordCount} 词",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary
                        )
                        IconButton(onClick = { renaming = group }) { Icon(Icons.Default.Edit, "重命名") }
                        IconButton(onClick = { groupToDelete = group }) {
                            Icon(
                                Icons.Default.Delete,
                                contentDescription = "删除分组",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }
        }
    }

    renaming?.let { g ->
        var name by remember(g.id) { mutableStateOf(g.name) }
        AlertDialog(onDismissRequest = { renaming = null }, title = { Text("重命名词单") },
            text = { OutlinedTextField(name, { name = it }, singleLine = true) },
            confirmButton = { TextButton(enabled = name.isNotBlank(), onClick = {
                renaming = null
                scope.launch { repository.renameGroup(g.id, name, g.description) }
            }) { Text("保存") } })
    }
    if (showCreateDialog) {
        AlertDialog(
            onDismissRequest = { showCreateDialog = false },
            title = { Text("新建学习分组") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = newGroupName,
                        onValueChange = { newGroupName = it },
                        label = { Text("分组名称") },
                        singleLine = true
                    )
                    OutlinedTextField(
                        value = newGroupDesc,
                        onValueChange = { newGroupDesc = it },
                        label = { Text("备注（可选）") },
                        singleLine = true
                    )
                }
            },
            confirmButton = {
                Button(
                    enabled = newGroupName.isNotBlank(),
                    onClick = {
                        val name = newGroupName.trim()
                        val desc = newGroupDesc.trim()
                        newGroupName = ""
                        newGroupDesc = ""
                        showCreateDialog = false
                        scope.launch { repository.createGroup(name, desc) }
                    }
                ) { Text("创建") }
            },
            dismissButton = {
                TextButton(onClick = { showCreateDialog = false }) { Text("取消") }
            }
        )
    }

    groupToDelete?.let { g ->
        AlertDialog(
            onDismissRequest = { groupToDelete = null },
            title = { Text("删除分组") },
            text = { Text("确定要删除分组「${g.name}」吗？单词本身仍保留在全局词库中。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        val id = g.id
                        groupToDelete = null
                        scope.launch { repository.deleteGroup(id) }
                    }
                ) { Text("删除", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { groupToDelete = null }) { Text("取消") }
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GroupStudyScreen(
    group: GroupWithCount,
    control: PlayerController,
    showListening: () -> Unit,
    repository: OsmechoRepository,
    onBack: () -> Unit
) {
    val scope = rememberCoroutineScope()
    BackHandler(onBack = onBack)
    val session by control.vocab.active.collectAsState()
    val playback by control.state.collectAsState()
    val words by remember(group.id) { repository.observeWordsInGroup(group.id) }.collectAsState(initial = emptyList())

    var isCardMode by rememberSaveable(group.id) { mutableStateOf(true) }
    var hideKnown by rememberSaveable(group.id) { mutableStateOf(false) }
    var cardIndex by rememberSaveable(group.id) { mutableIntStateOf(0) }
    var sheetWord by remember { mutableStateOf<WordEntity?>(null) }

    val displayWords = remember(words, hideKnown) {
        if (hideKnown) words.filter { it.status != WordStatus.KNOWN } else words
    }

    if (cardIndex >= displayWords.size && displayWords.isNotEmpty()) {
        cardIndex = displayWords.lastIndex
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(group.name, fontWeight = FontWeight.Bold)
                        Text(
                            "${displayWords.size} 个单词 · 轻量化刷词模式",
                            style = MaterialTheme.typography.labelSmall,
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
                    ManualWordButton(repository, group.id)
                    IconButton(onClick = { isCardMode = !isCardMode }) {
                        Icon(
                            imageVector = if (isCardMode) Icons.Default.ViewList else Icons.Default.Style,
                            contentDescription = "切换刷词/列表模式"
                        )
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            if (words.isNotEmpty()) Column(Modifier.padding(horizontal = 16.dp)) {
                Button(onClick = {
                    if (session?.group != group.id) control.listen(group.id, words, com.boolzzz.osmecho.player.ListenOptions())
                    showListening()
                }, modifier = Modifier.fillMaxWidth()) {
                    Text(if (session?.group == group.id) "返回听词模式" else "🎧  听词模式 · 锁屏后台连播")
                }
                PackButton(repository, "group:${group.id}", "下载本词单离线语音",
                    remember(words) { words.associate { it.lemma to it.sampleSentence } })
                playback.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                FilterChip(
                    selected = hideKnown,
                    onClick = {
                        hideKnown = !hideKnown
                        cardIndex = 0
                    },
                    label = { Text("仅看未掌握") }
                )
                if (isCardMode && displayWords.isNotEmpty()) {
                    Text(
                        "${cardIndex + 1} / ${displayWords.size}",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }

            if (displayWords.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(32.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = if (words.isEmpty()) "该分组还没有单词，可以从视频高频词或字幕中一键加入。"
                        else "该分组的词都已标记为「已掌握」啦！",
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else if (isCardMode) {
                val currentWord = displayWords[cardIndex.coerceIn(0, displayWords.lastIndex)]
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 16.dp)
                ) {
                    key(currentWord.lemma) { WordStudyCardContent(
                        lemma = currentWord.lemma,
                        contextSentence = currentWord.sampleSentence,
                        repository = repository,
                        modifier = Modifier
                            .weight(1f)
                            .verticalScroll(rememberScrollState())
                            .padding(vertical = 8.dp)
                    ) }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        FilledTonalButton(
                            onClick = {
                                repository.tts.stopSpeaking()
                                cardIndex = (cardIndex - 1).coerceAtLeast(0)
                            },
                            enabled = cardIndex > 0,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null)
                            Text("上一个")
                        }
                        Button(
                            onClick = {
                                repository.tts.stopSpeaking()
                                cardIndex = (cardIndex + 1).coerceAtMost(displayWords.lastIndex)
                            },
                            enabled = cardIndex < displayWords.lastIndex,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("下一个")
                            Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null)
                        }
                    }
                }
            } else {
                LazyColumn(
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(displayWords, key = { it.lemma }) { w ->
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { sheetWord = w }
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Text(
                                            w.lemma,
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Text(
                                            WordStatus.label(w.status),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                    ExamBadges(repository, w.lemma)
                                    if (w.shortDefEn.isNotBlank()) {
                                        Text(
                                            w.shortDefEn,
                                            style = MaterialTheme.typography.bodySmall,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                                IconButton(onClick = { scope.launch { repository.speakWord(w.lemma) } }) {
                                    Icon(Icons.Default.VolumeUp, contentDescription = "发音")
                                }
                                IconButton(
                                    onClick = {
                                        scope.launch { repository.removeWordFromGroup(group.id, w.lemma) }
                                    }
                                ) {
                                    Icon(
                                        Icons.Default.Delete,
                                        contentDescription = "移出分组",
                                        modifier = Modifier.size(18.dp),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    sheetWord?.let { w ->
        WordDetailBottomSheet(
            lemma = w.lemma,
            contextSentence = w.sampleSentence,
            repository = repository,
            onDismiss = { sheetWord = null }
        )
    }
}
