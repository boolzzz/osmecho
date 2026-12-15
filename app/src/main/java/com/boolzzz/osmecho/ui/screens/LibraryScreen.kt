package com.boolzzz.osmecho.ui.screens

import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.material3.FilterChip
import androidx.compose.ui.graphics.Color
import com.boolzzz.osmecho.ui.components.ActionStrip
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.Book
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.boolzzz.osmecho.data.db.VideoWithStats
import com.boolzzz.osmecho.data.db.ImportStage
import com.boolzzz.osmecho.data.prefs.AppSettings
import com.boolzzz.osmecho.data.repo.OsmechoRepository
import kotlinx.coroutines.launch
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
    repository: OsmechoRepository,
    pendingSharedText: String?,
    onSharedTextConsumed: () -> Unit,
    onOpenVocab: (Long) -> Unit,
    onOpenPlayer: (Long) -> Unit
) {
    val scope = rememberCoroutineScope()
    val videos by repository.videosFlow.collectAsState(initial = emptyList())
    val settings by repository.prefs.settingsFlow.collectAsState(initial = AppSettings())

    val recentId by repository.prefs.recentVideoId.collectAsState(null)
    val recent = videos.firstOrNull { it.id == recentId && it.mediaPath.isNotBlank() }
        ?: videos.firstOrNull { it.playCount > 0 && it.mediaPath.isNotBlank() }
    var search by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf(0) }
    val filtered = remember(videos, filter, search) {
        videos.filter { v ->
            val started = v.playCount > 0 || v.lastPlayedPositionMs > 0
            (v.title.contains(search.trim(), true) || v.sourcePlatform.contains(search.trim(), true)) &&
                when (filter) {
                    1 -> started
                    2 -> !started && v.mediaPath.isNotBlank()
                    3 -> v.importStage != ImportStage.READY
                    else -> true
                }
        }
    }
    var showImportDialog by remember { mutableStateOf(false) }
    var urlInput by remember { mutableStateOf("") }
    var saveAsVideo by remember(settings.defaultSaveVideo) { mutableStateOf(settings.defaultSaveVideo) }
    var isImporting by remember { mutableStateOf(false) }
    var importProgress by remember { mutableStateOf("") }
    var importError by remember { mutableStateOf<String?>(null) }

    var pendingLocalMediaUri by remember { mutableStateOf<Uri?>(null) }
    var showLocalSubPrompt by remember { mutableStateOf(false) }
    var videoToDelete by remember { mutableStateOf<VideoWithStats?>(null) }

    LaunchedEffect(pendingSharedText) {
        if (!pendingSharedText.isNullOrBlank()) {
            urlInput = pendingSharedText
            showImportDialog = true
            onSharedTextConsumed()
        }
    }

    val pickLocalSubLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { subUri ->
        val mediaUri = pendingLocalMediaUri ?: return@rememberLauncherForActivityResult
        pendingLocalMediaUri = null
        scope.launch {
            isImporting = true
            importError = null
            importProgress = "准备导入本地媒体..."
            val res = repository.importFromLocal(mediaUri, subUri) { msg -> importProgress = msg }
            isImporting = false
            res.onFailure { importError = it.message }
        }
    }

    val pickLocalMediaLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            pendingLocalMediaUri = uri
            showLocalSubPrompt = true
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Osmecho", fontWeight = FontWeight.Bold)
                        Text(
                            "语料库  ·  ${videos.size} 段",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                actions = {
                    IconButton(
                        onClick = {
                            pickLocalMediaLauncher.launch(arrayOf("video/*", "audio/*"))
                        },
                        enabled = !isImporting
                    ) {
                        Icon(Icons.Default.FolderOpen, contentDescription = "导入本地音视频")
                    }
                }
            )
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = {
                    importError = null
                    showImportDialog = true
                }
            ) {
                Icon(Icons.Default.Add, contentDescription = "导入视频链接")
            }
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            if (isImporting) {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.5.dp)
                        Text(
                            text = importProgress.ifBlank { "正在处理视频..." },
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }
            }

            if (importError != null) {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = importError.orEmpty(),
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = { importError = null }) { Text("关闭") }
                    }
                }
            }

            if (videos.isEmpty() && !isImporting) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(32.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(
                            Icons.Default.Headphones,
                            contentDescription = null,
                            modifier = Modifier.size(56.dp),
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            "还没有学习语料",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            "点击右下角 + 粘贴 B站 / X / YouTube 链接，或在那些 App 中直接点「分享 → Osmecho」。\n先扫清高频词，再反复精听，让英语自然渗透！",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Button(onClick = { showImportDialog = true }) {
                                Icon(Icons.Default.Link, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("粘贴视频链接")
                            }
                            OutlinedButton(
                                onClick = { pickLocalMediaLauncher.launch(arrayOf("video/*", "audio/*")) }
                            ) {
                                Text("导入本地文件")
                            }
                        }
                    }
                }
            } else {
                LazyColumn(
                    contentPadding = PaddingValues(start = 16.dp, top = 12.dp, end = 16.dp, bottom = 96.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (recent != null && search.isBlank() && filter == 0) item(key = "resume") {
                        ContinueCard(recent) { onOpenPlayer(recent.id) }
                    }
                    item(key = "search") {
                        OutlinedTextField(search, { search = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(18.dp), placeholder = { Text("搜索标题或来源") })
                    }
                    item(key = "filters") {
                        ActionStrip {
                            listOf("全部", "学习中", "未开始", "待处理").forEachIndexed { i, title ->
                                FilterChip(filter == i, { filter = i }, label = { Text(title) })
                            }
                        }
                    }
                    if (filtered.isEmpty()) item { Text("没有匹配的语料", color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    items(filtered, key = { it.id }) { item ->
                        VideoLibraryCard(
                            video = item,
                            onPreStudyVocab = { onOpenVocab(item.id) },
                            onStartListening = { onOpenPlayer(item.id) },
                            onRetry = { scope.launch { repository.retryImport(item.id) } },
                            onDelete = { videoToDelete = item }
                        )
                    }
                }
            }
        }
    }

    if (showImportDialog) {
        AlertDialog(
            onDismissRequest = { if (!isImporting) showImportDialog = false },
            title = { Text("导入视频 / 音频") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        "支持 Bilibili、YouTube、X (Twitter) 链接，粘贴分享文案也可自动识别链接。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = urlInput,
                        onValueChange = { urlInput = it },
                        label = { Text("视频链接或分享文本") },
                        minLines = 2,
                        maxLines = 4,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (saveAsVideo) "保留轻量视频 (≤720p)" else "仅保存纯音频 (极省空间)",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = "熄屏后均支持后台继续精听",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(checked = saveAsVideo, onCheckedChange = { saveAsVideo = it })
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = urlInput.isNotBlank() && !isImporting,
                    onClick = {
                        val input = urlInput.trim()
                        showImportDialog = false
                        urlInput = ""
                        scope.launch {
                            isImporting = true
                            importError = null
                            importProgress = "正在启动离线解析..."
                            val res = repository.importFromUrl(input, saveAsVideo) { msg ->
                                importProgress = msg
                            }
                            isImporting = false
                            res.onFailure { importError = it.message ?: "导入失败" }
                        }
                    }
                ) { Text("开始下载并解析") }
            },
            dismissButton = {
                TextButton(onClick = { showImportDialog = false }) { Text("取消") }
            }
        )
    }

    if (showLocalSubPrompt) {
        AlertDialog(
            onDismissRequest = {
                showLocalSubPrompt = false
                pendingLocalMediaUri = null
            },
            title = { Text("是否附带本地字幕文件？") },
            text = { Text("如果你手头有 .srt 或 .vtt 字幕文件可以直接导入；如果没有，也可以跳过，后续使用 AI 自动语音转字幕。") },
            confirmButton = {
                Button(
                    onClick = {
                        showLocalSubPrompt = false
                        pickLocalSubLauncher.launch(arrayOf("*/*"))
                    }
                ) { Text("选择字幕文件") }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        val uri = pendingLocalMediaUri
                        showLocalSubPrompt = false
                        pendingLocalMediaUri = null
                        if (uri != null) {
                            scope.launch {
                                isImporting = true
                                importError = null
                                importProgress = "正在导入本地媒体..."
                                val res = repository.importFromLocal(uri, null) { msg -> importProgress = msg }
                                isImporting = false
                                res.onFailure { importError = it.message }
                            }
                        }
                    }
                ) { Text("无字幕直接导入") }
            }
        )
    }

    videoToDelete?.let { v ->
        AlertDialog(
            onDismissRequest = { videoToDelete = null },
            title = { Text("删除本地语料") },
            text = { Text("确定要删除《${v.title}》的本地音视频与字幕吗？你在全局词库和分组里的单词不会丢失。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        val id = v.id
                        videoToDelete = null
                        scope.launch { repository.deleteVideo(id) }
                    }
                ) { Text("删除", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { videoToDelete = null }) { Text("取消") }
            }
        )
    }
}

@Composable
private fun VideoLibraryCard(
    video: VideoWithStats,
    onPreStudyVocab: () -> Unit,
    onStartListening: () -> Unit,
    onRetry: () -> Unit,
    onDelete: () -> Unit
) {
    val comprehensionRatio = if (video.totalOccurrences > 0) {
        video.knownOccurrences.toFloat() / video.totalOccurrences.toFloat()
    } else 0f
    val newWordsCount = (video.totalWords - video.knownWords - video.learningWords).coerceAtLeast(0)

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(20.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(
                    modifier = Modifier
                        .size(width = 104.dp, height = 68.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                    contentAlignment = Alignment.Center
                ) {
                    val thumb = video.thumbnailPath?.let { File(it) }?.takeIf { it.exists() }
                    if (thumb != null) {
                        AsyncImage(
                            model = thumb,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Icon(
                            imageVector = if (video.isVideo) Icons.Default.Videocam else Icons.Default.Audiotrack,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(30.dp)
                        )
                    }
                }

                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = video.title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        AssistChip(
                            onClick = {},
                            label = { Text(video.sourcePlatform, style = MaterialTheme.typography.labelSmall) },
                            modifier = Modifier.height(24.dp)
                        )
                        Text(
                            text = "${if (video.isVideo) "视频" else "纯音频"} · ${formatDuration(video.durationMs)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                IconButton(onClick = onDelete, modifier = Modifier.size(32.dp)) {
                    Icon(
                        Icons.Default.Delete,
                        contentDescription = "删除",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            if (video.importStage != ImportStage.READY && video.mediaPath.isNotBlank()) {
                Text("可播放  ·  ${video.importMessage.ifBlank { "正在准备字幕" }}",
                    color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall)
            } else if (video.importMessage.isNotBlank()) {
                Text(video.importMessage, style = MaterialTheme.typography.bodySmall)
            }
            if (video.importStage in setOf(ImportStage.PARTIAL, ImportStage.FAILED)) {
                TextButton(onClick = onRetry) { Text("重试导入") }
            }
            // LingQ Comprehensible Input Progress Bar
            if (video.totalWords > 0) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    val level = when {
                        comprehensionRatio >= .96f -> "适合泛听"
                        comprehensionRatio >= .90f -> "适合精听"
                        else -> "建议先扫词"
                    }
                    Text("$level  ·  已掌握 ${video.knownOccurrences} / ${video.totalOccurrences} 词次",
                        style = MaterialTheme.typography.bodyMedium)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "词汇覆盖率 ${(comprehensionRatio * 100).toInt()}%",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = "新词 $newWordsCount · 学习中 ${video.learningWords}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    LinearProgressIndicator(
                        progress = { comprehensionRatio.coerceIn(0f, 1f) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(3.dp))
                    )
                }
            } else if (video.importStage == ImportStage.READY) {
                Text(
                    text = "暂无字幕词频（进入播放器可一键 AI 语音转字幕）",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                FilledTonalButton(
                    enabled = video.totalWords > 0,
                    onClick = onPreStudyVocab,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Default.Book, contentDescription = null, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("预习词表")
                }
                Button(
                    enabled = video.mediaPath.isNotBlank(),
                    onClick = onStartListening,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Default.Headphones, contentDescription = null, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("开始精听")
                }
            }
        }
    }
}

fun formatDuration(ms: Long): String {
    if (ms <= 0L) return "00:00"
    val totalSec = ms / 1000
    val hours = totalSec / 3600
    val minutes = (totalSec % 3600) / 60
    val seconds = totalSec % 60
    return if (hours > 0) "%d:%02d:%02d".format(hours, minutes, seconds)
    else "%02d:%02d".format(minutes, seconds)
}

@Composable
private fun ContinueCard(video: VideoWithStats, open: () -> Unit) {
    val ratio = (video.lastPlayedPositionMs.toFloat() / video.durationMs.coerceAtLeast(1)).coerceIn(0f, 1f)
    val remaining = (video.durationMs - video.lastPlayedPositionMs).coerceAtLeast(0)
    Card(shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF075B56), contentColor = Color.White)) {
        Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Headphones, null, Modifier.size(18.dp))
                Text("   继续精听   /   ${video.sourcePlatform}", style = MaterialTheme.typography.labelLarge)
            }
            Text(video.title, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            LinearProgressIndicator(progress = { ratio }, modifier = Modifier.fillMaxWidth(),
                color = Color(0xFF99EDDA), trackColor = Color.White.copy(alpha = .22f))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween) {
                Text(if (video.durationMs == 0L) formatDuration(video.lastPlayedPositionMs)
                    else "剩余 ${formatDuration(remaining)}", style = MaterialTheme.typography.bodyMedium)
                FilledTonalButton(open) { Text(if (ratio == 1f) "重新播放" else "继续播放") }
            }
        }
    }
}
