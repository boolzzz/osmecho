package com.boolzzz.osmecho.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.Book
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Forward5
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Replay5
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.ui.PlayerView
import com.boolzzz.osmecho.data.db.SubtitleLineEntity
import com.boolzzz.osmecho.data.db.WordStatus
import com.boolzzz.osmecho.data.repo.OsmechoRepository
import com.boolzzz.osmecho.domain.TextAnalyzer
import com.boolzzz.osmecho.player.PlayerController
import com.boolzzz.osmecho.ui.components.WordDetailBottomSheet
import com.boolzzz.osmecho.ui.theme.WordLearningBgDark
import com.boolzzz.osmecho.ui.theme.WordLearningBgLight
import com.boolzzz.osmecho.ui.theme.WordLearningTextDark
import com.boolzzz.osmecho.ui.theme.WordLearningTextLight
import com.boolzzz.osmecho.ui.theme.WordNewBgDark
import com.boolzzz.osmecho.ui.theme.WordNewBgLight
import com.boolzzz.osmecho.ui.theme.WordNewTextDark
import com.boolzzz.osmecho.ui.theme.WordNewTextLight
import kotlinx.coroutines.launch

enum class SubtitleDisplayMode(val label: String) {
    BLIND("盲听"),
    ENGLISH_ONLY("仅英文"),
    BILINGUAL("中英双语")
}

private val SPEED_OPTIONS = listOf(0.75f, 0.85f, 1.0f, 1.15f, 1.25f, 1.5f)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlayerScreen(
    videoId: Long?,
    repository: OsmechoRepository,
    playerController: PlayerController,
    onOpenVideoVocab: (Long) -> Unit
) {
    val scope = rememberCoroutineScope()
    val playerState by playerController.state.collectAsState()
    val allWords by repository.allWordsFlow.collectAsState(initial = emptyList())
    val wordStatusMap = remember(allWords) { allWords.associate { it.lemma to it.status } }

    val effectiveVideoId = videoId ?: playerState.currentVideoId
    if (effectiveVideoId == null) {
        Scaffold(topBar = { TopAppBar(title = { Text("精听播放器", fontWeight = FontWeight.Bold) }) }) { padding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .padding(32.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        Icons.Default.Headphones,
                        contentDescription = null,
                        modifier = Modifier.size(56.dp),
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Text("请先从「语料库」选择一个视频开始精听", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        return
    }

    val video by repository.observeVideo(effectiveVideoId).collectAsState(initial = null)
    val subtitles by repository.observeSubtitles(effectiveVideoId).collectAsState(initial = emptyList())

    var audioOnlyUiMode by remember(effectiveVideoId) { mutableStateOf(false) }
    var subtitleMode by remember { mutableStateOf(SubtitleDisplayMode.BILINGUAL) }
    var showSpeedMenu by remember { mutableStateOf(false) }
    var tappedWordInfo by remember { mutableStateOf<Pair<String, String>?>(null) } // lemma to contextSentence
    var aiTaskStatus by remember { mutableStateOf<String?>(null) }
    var aiTaskRunning by remember { mutableStateOf(false) }

    val listState = rememberLazyListState()

    // Load media into Media3 PlaybackService
    LaunchedEffect(video?.id) {
        video?.let { v ->
            playerController.loadVideo(v, autoPlay = true)
        }
    }

    // Save playback position when leaving screen
    DisposableEffect(effectiveVideoId) {
        onDispose {
            val pos = playerController.state.value.positionMs
            if (pos > 0L) {
                scope.launch { repository.updatePlaybackPosition(effectiveVideoId, pos) }
            }
        }
    }

    val currentSubIndex = remember(playerState.positionMs, subtitles) {
        val pos = playerState.positionMs
        subtitles.indexOfLast { pos >= it.startMs && pos <= it.endMs + 250L }
            .takeIf { it >= 0 }
            ?: subtitles.indexOfLast { pos >= it.startMs }.coerceAtLeast(-1)
    }

    // Smooth auto-scroll to active subtitle line
    LaunchedEffect(currentSubIndex, subtitleMode) {
        if (currentSubIndex >= 0 && subtitleMode != SubtitleDisplayMode.BLIND) {
            runCatching {
                listState.animateScrollToItem((currentSubIndex - 1).coerceAtLeast(0))
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = video?.title ?: "精听中...",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                },
                actions = {
                    if (video?.isVideo == true) {
                        IconButton(onClick = { audioOnlyUiMode = !audioOnlyUiMode }) {
                            Icon(
                                imageVector = if (audioOnlyUiMode) Icons.Default.Videocam else Icons.Default.Audiotrack,
                                contentDescription = "切换视频/纯音频显示"
                            )
                        }
                    }
                    IconButton(onClick = { onOpenVideoVocab(effectiveVideoId) }) {
                        Icon(Icons.Default.Book, contentDescription = "本视频高频词")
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
            // Video Viewport (or compact audio header)
            val currentPlayer = playerController.mediaPlayer
            if (video?.isVideo == true && !audioOnlyUiMode && currentPlayer != null) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(16f / 9f)
                        .background(Color.Black)
                ) {
                    AndroidView(
                        factory = { ctx ->
                            PlayerView(ctx).apply {
                                useController = false
                                player = currentPlayer
                            }
                        },
                        update = { pv ->
                            if (pv.player !== currentPlayer) {
                                pv.player = currentPlayer
                            }
                        },
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }

            // Quick Controls Strip (Subtitle mode, Speed, A-B Repeat)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                AssistChip(
                    onClick = {
                        subtitleMode = when (subtitleMode) {
                            SubtitleDisplayMode.BILINGUAL -> SubtitleDisplayMode.ENGLISH_ONLY
                            SubtitleDisplayMode.ENGLISH_ONLY -> SubtitleDisplayMode.BLIND
                            SubtitleDisplayMode.BLIND -> SubtitleDisplayMode.BILINGUAL
                        }
                    },
                    label = { Text(subtitleMode.label) },
                    leadingIcon = {
                        Icon(
                            imageVector = if (subtitleMode == SubtitleDisplayMode.BLIND)
                                Icons.Default.VisibilityOff else Icons.Default.Subtitles,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                )

                Box {
                    AssistChip(
                        onClick = { showSpeedMenu = true },
                        label = { Text("${playerState.playbackSpeed}x") },
                        leadingIcon = {
                            Icon(Icons.Default.Speed, contentDescription = null, modifier = Modifier.size(16.dp))
                        }
                    )
                    DropdownMenu(
                        expanded = showSpeedMenu,
                        onDismissRequest = { showSpeedMenu = false }
                    ) {
                        SPEED_OPTIONS.forEach { sp ->
                            DropdownMenuItem(
                                text = { Text("${sp}x") },
                                onClick = {
                                    playerController.setSpeed(sp)
                                    showSpeedMenu = false
                                }
                            )
                        }
                    }
                }

                // A-B Loop button
                val abLabel = when {
                    playerState.loopStartMs == null -> "A-B 复读"
                    playerState.loopEndMs == null -> "设 B 点"
                    else -> "清除循环"
                }
                AssistChip(
                    onClick = {
                        when {
                            playerState.loopStartMs == null -> playerController.markLoopA()
                            playerState.loopEndMs == null -> playerController.markLoopB()
                            else -> playerController.clearLoop()
                        }
                    },
                    label = { Text(abLabel) },
                    leadingIcon = {
                        Icon(Icons.Default.Repeat, contentDescription = null, modifier = Modifier.size(16.dp))
                    }
                )
            }

            // Active Loop Banner
            playerState.loopModeLabel?.let { label ->
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        val rangeText = if (playerState.loopStartMs != null && playerState.loopEndMs != null) {
                            "$label (${formatDuration(playerState.loopStartMs!!)} - ${formatDuration(playerState.loopEndMs!!)})"
                        } else label
                        Text(rangeText, style = MaterialTheme.typography.labelMedium)
                        IconButton(
                            onClick = { playerController.clearLoop() },
                            modifier = Modifier.size(24.dp)
                        ) {
                            Icon(Icons.Default.Close, contentDescription = "关闭循环", modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }

            // AI Helper Banner (missing subtitles or missing Chinese translations)
            if (aiTaskRunning || aiTaskStatus != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (aiTaskRunning) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    }
                    Text(
                        text = aiTaskStatus.orEmpty(),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            } else if (subtitles.isNotEmpty() && subtitles.all { it.textZh.isBlank() } && subtitleMode == SubtitleDisplayMode.BILINGUAL) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.End
                ) {
                    FilledTonalButton(
                        onClick = {
                            scope.launch {
                                aiTaskRunning = true
                                aiTaskStatus = "正在用 AI 补全中文字幕..."
                                val res = repository.translateVideoSubtitles(effectiveVideoId)
                                aiTaskRunning = false
                                aiTaskStatus = res.fold(
                                    onSuccess = { "已翻译 $it 句字幕" },
                                    onFailure = { "翻译失败：${it.message}" }
                                )
                            }
                        }
                    ) {
                        Icon(Icons.Default.Translate, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("AI 补全中文对照")
                    }
                }
            }

            // Main Subtitle Area
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                when {
                    subtitles.isEmpty() -> {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(28.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Text("该视频目前没有字幕", style = MaterialTheme.typography.titleMedium)
                            Spacer(Modifier.height(8.dp))
                            Text(
                                "可以使用 AI 语音转字幕，自动生成带时间轴的英文字幕并提取高频生词。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(Modifier.height(14.dp))
                            Button(
                                enabled = !aiTaskRunning,
                                onClick = {
                                    scope.launch {
                                        aiTaskRunning = true
                                        aiTaskStatus = "正在上传音频并 AI 转写字幕，请稍候..."
                                        val res = repository.transcribeExistingVideo(effectiveVideoId)
                                        aiTaskRunning = false
                                        aiTaskStatus = res.fold(
                                            onSuccess = { "转写完成，共生成 $it 句字幕！" },
                                            onFailure = { "转写失败：${it.message}" }
                                        )
                                    }
                                }
                            ) {
                                Text("一键 AI 语音转字幕")
                            }
                        }
                    }

                    subtitleMode == SubtitleDisplayMode.BLIND -> {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(32.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Icon(
                                Icons.Default.Headphones,
                                contentDescription = null,
                                modifier = Modifier.size(64.dp),
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Spacer(Modifier.height(12.dp))
                            Text(
                                "盲听模式 · 专注声音输入",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                "支持锁屏后台播放；没听清随时点「单句循环」或切回字幕核对。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(Modifier.height(16.dp))
                            if (currentSubIndex in subtitles.indices) {
                                val line = subtitles[currentSubIndex]
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    FilledTonalButton(
                                        onClick = { playerController.setSingleSentenceLoop(line.startMs, line.endMs) }
                                    ) {
                                        Icon(Icons.Default.RepeatOne, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("循环当前句")
                                    }
                                    Button(onClick = { subtitleMode = SubtitleDisplayMode.ENGLISH_ONLY }) {
                                        Text("偷看英文字幕")
                                    }
                                }
                            }
                        }
                    }

                    else -> {
                        LazyColumn(
                            state = listState,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxSize()
                        ) {
                            itemsIndexed(subtitles, key = { _, line -> line.id }) { index, line ->
                                val isActive = index == currentSubIndex
                                val isLooped = playerState.loopStartMs == line.startMs &&
                                    playerState.loopEndMs == line.endMs &&
                                    playerState.loopModeLabel == "单句循环"
                                SubtitleSentenceCard(
                                    line = line,
                                    isActive = isActive,
                                    isLooped = isLooped,
                                    showChinese = subtitleMode == SubtitleDisplayMode.BILINGUAL,
                                    wordStatusMap = wordStatusMap,
                                    onSeekToLine = { playerController.seekTo(line.startMs) },
                                    onToggleLoopLine = {
                                        playerController.setSingleSentenceLoop(line.startMs, line.endMs)
                                    },
                                    onWordClick = { lemma ->
                                        playerController.pause()
                                        tappedWordInfo = lemma to line.textEn
                                    }
                                )
                            }
                        }
                    }
                }
            }

            // Bottom Transport Controls
            Surface(tonalElevation = 4.dp, shadowElevation = 6.dp) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                ) {
                    val dur = playerState.durationMs.coerceAtLeast(1L)
                    val pos = playerState.positionMs.coerceIn(0L, dur)
                    Slider(
                        value = pos.toFloat(),
                        onValueChange = { playerController.seekTo(it.toLong()) },
                        valueRange = 0f..dur.toFloat(),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(formatDuration(pos), style = MaterialTheme.typography.labelSmall)
                        Text(formatDuration(dur), style = MaterialTheme.typography.labelSmall)
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(
                            onClick = {
                                if (subtitles.isNotEmpty()) {
                                    val targetIdx = (currentSubIndex - 1).coerceAtLeast(0)
                                    playerController.seekTo(subtitles[targetIdx].startMs)
                                }
                            }
                        ) {
                            Icon(Icons.Default.SkipPrevious, contentDescription = "上一句")
                        }
                        IconButton(onClick = { playerController.seekBy(-5000L) }) {
                            Icon(Icons.Default.Replay5, contentDescription = "后退5秒")
                        }
                        FilledIconButton(
                            onClick = { playerController.togglePlayPause() },
                            modifier = Modifier.size(52.dp)
                        ) {
                            Icon(
                                imageVector = if (playerState.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                contentDescription = "播放/暂停",
                                modifier = Modifier.size(30.dp)
                            )
                        }
                        IconButton(onClick = { playerController.seekBy(5000L) }) {
                            Icon(Icons.Default.Forward5, contentDescription = "前进5秒")
                        }
                        IconButton(
                            onClick = {
                                if (subtitles.isNotEmpty()) {
                                    val targetIdx = (currentSubIndex + 1).coerceAtMost(subtitles.lastIndex)
                                    playerController.seekTo(subtitles[targetIdx].startMs)
                                }
                            }
                        ) {
                            Icon(Icons.Default.SkipNext, contentDescription = "下一句")
                        }
                    }
                }
            }
        }
    }

    tappedWordInfo?.let { (lemma, sentence) ->
        WordDetailBottomSheet(
            lemma = lemma,
            contextSentence = sentence,
            repository = repository,
            onDismiss = { tappedWordInfo = null }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SubtitleSentenceCard(
    line: SubtitleLineEntity,
    isActive: Boolean,
    isLooped: Boolean,
    showChinese: Boolean,
    wordStatusMap: Map<String, Int>,
    onSeekToLine: () -> Unit,
    onToggleLoopLine: () -> Unit,
    onWordClick: (String) -> Unit
) {
    val isDark = isSystemInDarkTheme()
    val tokens = remember(line.textEn) { TextAnalyzer.tokenizeLineForClickableWords(line.textEn) }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onSeekToLine),
        colors = CardDefaults.cardColors(
            containerColor = if (isActive) {
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
            } else {
                MaterialTheme.colorScheme.surface
            }
        ),
        border = if (isActive) BorderStroke(1.2.dp, MaterialTheme.colorScheme.primary) else null
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = formatDuration(line.startMs),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                IconButton(
                    onClick = onToggleLoopLine,
                    modifier = Modifier.size(28.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.RepeatOne,
                        contentDescription = "单句循环",
                        tint = if (isLooped) MaterialTheme.colorScheme.tertiary
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            // Clickable LingQ-highlighted English words
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                tokens.forEach { token ->
                    val lemma = token.lemma
                    if (lemma == null) {
                        val trimmed = token.displayText.trim()
                        if (trimmed.isNotEmpty()) {
                            Text(
                                text = trimmed,
                                style = MaterialTheme.typography.bodyLarge
                            )
                        }
                    } else {
                        val isStop = TextAnalyzer.isStopWord(lemma)
                        val status = wordStatusMap[lemma] ?: WordStatus.NEW
                        val (bg, fg) = when {
                            isStop || status == WordStatus.KNOWN -> Color.Transparent to MaterialTheme.colorScheme.onSurface
                            status == WordStatus.LEARNING -> {
                                if (isDark) WordLearningBgDark to WordLearningTextDark
                                else WordLearningBgLight to WordLearningTextLight
                            }
                            else -> {
                                if (isDark) WordNewBgDark to WordNewTextDark
                                else WordNewBgLight to WordNewTextLight
                            }
                        }

                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(5.dp))
                                .background(bg)
                                .clickable { onWordClick(lemma) }
                                .padding(horizontal = 3.dp, vertical = 1.dp)
                        ) {
                            Text(
                                text = token.displayText,
                                style = MaterialTheme.typography.bodyLarge,
                                color = fg,
                                fontWeight = if (isActive) FontWeight.Medium else FontWeight.Normal
                            )
                        }
                    }
                }
            }

            if (showChinese && line.textZh.isNotBlank()) {
                Text(
                    text = line.textZh,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
