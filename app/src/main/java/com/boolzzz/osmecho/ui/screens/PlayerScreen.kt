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

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextLayoutResult
import kotlin.math.roundToInt
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.ui.PlayerView
import com.boolzzz.osmecho.data.prefs.*
import com.boolzzz.osmecho.domain.TextAnalyzer
import com.boolzzz.osmecho.player.*
import com.boolzzz.osmecho.ui.components.*
import com.boolzzz.osmecho.ui.theme.*
import kotlinx.coroutines.flow.*

internal fun lineAt(lines: List<SubtitleLineEntity>, ms: Long): Int {
    var lo = 0
    var hi = lines.size
    while (lo < hi) {
        val mid = (lo + hi) ushr 1
        if (lines[mid].startMs <= ms) lo = mid + 1 else hi = mid
    }
    return lo - 1
}

@Composable
fun PlayerScreen(videoId: Long?, repository: OsmechoRepository, playerController: PlayerController,
    onOpenVideoVocab: (Long) -> Unit) {
    val state by playerController.state.collectAsState()
    if (videoId == null) {
        Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(state.error ?: "从语料库选择一段音视频，开始精听")
                if (state.error != null) TextButton(playerController::retry) { Text("重试") }
            }
        }
        return
    }
    key(videoId) { VideoReader(videoId, repository, playerController, state, onOpenVideoVocab) }
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
private fun VideoReader(id: Long, repo: OsmechoRepository, control: PlayerController,
    state: PlayerUiState, vocab: (Long) -> Unit) {
    val video by remember { repo.observeVideo(id) }.collectAsState(null)
    val lines by remember { repo.observeSubtitles(id) }.collectAsState(emptyList())
    val words by remember { repo.observeVideoWords(id) }.collectAsState(emptyList())
    val statuses = remember(words) { words.associate { it.lemma to it.status } }
    val settings by repo.prefs.settingsFlow.collectAsState(AppSettings())
    var mode by androidx.compose.runtime.saveable.rememberSaveable(settings.defaultSubtitleMode) { mutableStateOf(settings.defaultSubtitleMode) }
    val index by remember(lines) {
        control.position.map { lineAt(lines, it) }.distinctUntilChanged()
    }.collectAsState(-1)
    val line = lines.getOrNull(index)
    var loopTarget by remember { mutableStateOf<SubtitleLineEntity?>(null) }
    var sheet by remember { mutableStateOf<Pair<String, String>?>(null) }
    var resume by remember { mutableStateOf(false) }
    var showVideo by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(true) }
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    val colors = MaterialTheme.colorScheme
    val range = state.loop
    loopTarget?.let { target ->
        val current = range?.takeIf { it.sentenceStart == target.startMs }
        AlertDialog(onDismissRequest = { loopTarget = null }, title = { Text("单句循环设置") }, text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(target.textEn, style = MaterialTheme.typography.bodyLarge)
                listOf(2, 3, 5, 0).forEach { rounds ->
                    FilterChip(current?.count == rounds, {
                        control.repeatLine(target.startMs, target.endMs, rounds)
                        loopTarget = null
                    }, { Text(if (rounds == 0) "无限循环" else "循环 $rounds 次") }, Modifier.fillMaxWidth())
                }
            }
        }, dismissButton = {
            if (current != null) TextButton({ control.clearLoop(); loopTarget = null }) { Text("取消循环") }
        }, confirmButton = { TextButton({ loopTarget = null }) { Text("关闭") } })
    }
    val ai: () -> Unit = {
        scope.launch {
            busy = true
            val result = if (lines.isEmpty()) repo.transcribeExistingVideo(id) else repo.translateVideoSubtitles(id)
            message = result.fold({ "已处理 $it 句" }, { it.message })
            busy = false
        }
    }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(video?.title.orEmpty(), Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.titleMedium)
            if (video?.isVideo == true) IconButton({ showVideo = !showVideo }) {
                Icon(if (showVideo) Icons.Default.VisibilityOff else Icons.Default.Visibility, "显示或隐藏画面")
            }
            IconButton({ vocab(id) }) { Icon(Icons.Default.Book, "预习词表") }
        }
        if (showVideo && video?.isVideo == true) {
            AndroidView(factory = { PlayerView(it).apply { useController = false } },
                modifier = Modifier.fillMaxWidth().fillMaxHeight(.24f),
                onReset = null, onRelease = { it.player = null }, update = { it.player = control.mediaPlayer })
        }
        Box(Modifier.padding(horizontal = 12.dp)) {
            ActionStrip {
                AssistChip({ mode = SubtitleMode.entries[(mode.ordinal + 1) % 3] },
                    { Text(when (mode) {
                        SubtitleMode.BILINGUAL -> "双语"
                        SubtitleMode.ENGLISH_ONLY -> "英文"
                        SubtitleMode.BLIND -> "盲听"
                    }) })
                SpeedPicker(state.playbackSpeed, control::setSpeed)
                AssistChip(control::markAB, { Text(when {
                    range == null -> "设 A"
                    range.end == null -> "设 B"
                    else -> "取消循环"
                }) })
                if (lines.isNotEmpty() && lines.any { it.textZh.isBlank() })
                    AssistChip(ai, { Text("补全中文") }, enabled = !busy)
            }
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (state.error != null || message != null) {
            Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(state.error ?: message.orEmpty(), Modifier.weight(1f), color = colors.error,
                    style = MaterialTheme.typography.bodySmall)
                if (state.error != null) TextButton(control::retry) { Text("重试") }
                TextButton({ control.dismissError(); message = null }) { Text("关闭") }
            }
        }
        if (range != null) {
            val label = when {
                range.count == 1 -> "原句回放"
                range.sentence -> "单句 ${range.round} / ${if (range.count == 0) "∞" else range.count}"
                range.end == null -> "已设 A"
                else -> "A–B 循环"
            }
            Text("$label   ${formatDuration(range.start)} – ${range.end?.let(::formatDuration) ?: "…"}   ×",
                Modifier.clickable { control.clearLoop() }.padding(14.dp, 4.dp),
                style = MaterialTheme.typography.labelLarge, color = colors.primary)
        }
        Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
            when {
                lines.isEmpty() -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(video?.importMessage.orEmpty().ifBlank { "暂无英文字幕" })
                    Button(ai, enabled = !busy && video?.importStage in listOf(ImportStage.READY, ImportStage.PARTIAL)) {
                        Text("AI 语音转字幕")
                    }
                }
                mode == SubtitleMode.BLIND -> {
                    var peek by remember { mutableStateOf(false) }
                    Column(Modifier.padding(16.dp).verticalScroll(rememberScrollState()),
                        horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(if (peek) line?.textEn.orEmpty() else "第 ${index + 1} / ${lines.size} 句",
                            style = MaterialTheme.typography.titleLarge)
                        Text("按住偷看当前句", Modifier.padding(12.dp).background(colors.primaryContainer, RoundedCornerShape(30.dp))
                            .pointerInput(Unit) { detectTapGestures(onPress = {
                                peek = true
                                try { tryAwaitRelease() } finally { peek = false }
                            }) }.padding(20.dp, 14.dp), color = colors.onPrimaryContainer)
                    }
                }
                else -> Transcript(lines, index, statuses, mode, control, range?.sentenceStart, { loopTarget = it }, state.clipRequest) { key, sentence ->
                    resume = settings.pauseOnWordTap && state.isPlaying
                    if (settings.pauseOnWordTap) control.pause()
                    sheet = key to sentence
                }
            }
        }
        Surface(color = colors.surface) {
            Column(Modifier.padding(horizontal = 16.dp)) {
                Timeline(control, state.durationMs)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically) {
                    IconButton({ lines.getOrNull(index - 1)?.let { control.seekTo(it.startMs) } }, enabled = index > 0) {
                        Icon(Icons.Default.SkipPrevious, "上一句")
                    }
                    IconButton({ control.seekBy(-5000) }) { Icon(Icons.Default.Replay5, "后退五秒") }
                    FilledIconButton(control::togglePlayPause, Modifier.size(54.dp)) {
                        Icon(if (state.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, "播放或暂停", Modifier.size(32.dp))
                    }
                    IconButton({ control.seekBy(5000) }) { Icon(Icons.Default.Forward5, "前进五秒") }
                    IconButton({ lines.getOrNull(index + 1)?.let { control.seekTo(it.startMs) } }, enabled = index < lines.lastIndex) {
                        Icon(Icons.Default.SkipNext, "下一句")
                    }
                }
                Spacer(Modifier.height(6.dp))
            }
        }
    }
    sheet?.let { (key, sentence) ->
        WordDetailBottomSheet(key, sentence, repo, beforeJump = { resume = false; sheet = null }) {
            sheet = null
            if (resume && settings.resumeAfterWordSheet) control.resumeIfCurrent(id)
        }
    }
}

@Composable
private fun SpeedPicker(speed: Float, change: (Float) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        AssistChip({ expanded = true }, { Text("$speed×") })
        DropdownMenu(expanded, { expanded = false }) {
            Column(Modifier.width(296.dp).padding(horizontal = 16.dp)) {
                Text("播放速度  $speed×", style = MaterialTheme.typography.titleMedium)
                Slider(speed, { change((it * 20).roundToInt() / 20f) }, valueRange = 0.5f..2f, steps = 29)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    listOf(.75f, 1f, 1.25f, 1.5f).forEach { preset ->
                        TextButton({ change(preset); expanded = false }, contentPadding = PaddingValues(3.dp)) {
                            Text("$preset×")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Timeline(control: PlayerController, duration: Long) {
    val position by control.position.collectAsState()
    var preview by remember { mutableStateOf<Long?>(null) }
    val time = preview ?: position
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(formatDuration(time), style = MaterialTheme.typography.labelSmall)
        Slider(time.toFloat(), { preview = it.toLong() }, Modifier.weight(1f).padding(horizontal = 8.dp),
            enabled = duration > 0, valueRange = 0f..duration.coerceAtLeast(1).toFloat(),
            onValueChangeFinished = { preview?.let(control::seekTo); preview = null })
        Text(formatDuration(duration), style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
@OptIn(ExperimentalFoundationApi::class)
private fun Transcript(lines: List<SubtitleLineEntity>, index: Int, statuses: Map<String, Int>,
    mode: SubtitleMode, control: PlayerController, repeating: Long?,
    configure: (SubtitleLineEntity) -> Unit, clipRequest: Long, onWord: (String, String) -> Unit) {
    val scroll = rememberLazyListState()
    val dragging by scroll.interactionSource.collectIsDraggedAsState()
    var follow by remember(clipRequest) { mutableStateOf(true) }
    LaunchedEffect(dragging) { if (dragging) follow = false }
    LaunchedEffect(index, follow) {
        if (follow && index in lines.indices) scroll.animateScrollToItem(index, -scroll.layoutInfo.viewportEndOffset / 4)
    }
    val palette = MaterialTheme.colorScheme
    val dark = isSystemInDarkTheme()
    val tap by rememberUpdatedState(onWord)
    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), state = scroll, contentPadding = PaddingValues(10.dp)) {
            itemsIndexed(lines, key = { _, l -> l.id }) { i, l ->
                val active = i == index
                val annotated = remember(l.textEn, statuses, dark) {
                    buildAnnotatedString {
                        TextAnalyzer.tokenizeLineForClickableWords(l.textEn).forEach { token ->
                            val start = length
                            append(token.displayText)
                            val lemma = token.lemma ?: return@forEach
                            val bg = when (statuses[lemma]) {
                                WordStatus.NEW -> if (dark) WordNewBgDark else WordNewBgLight
                                WordStatus.LEARNING -> if (dark) WordLearningBgDark else WordLearningBgLight
                                else -> null
                            }
                            if (bg != null) addStyle(SpanStyle(background = bg), start, length)
                            addStringAnnotation("word", lemma, start, length)
                        }
                    }
                }
                val jump = {
                    control.seekTo(l.startMs)
                    control.resumeIfCurrent(l.videoId)
                }
                var layout by remember(l.textEn) { mutableStateOf<TextLayoutResult?>(null) }
                Column(Modifier.fillMaxWidth().background(if (active) palette.primaryContainer else palette.background,
                    RoundedCornerShape(14.dp)).combinedClickable(onClick = jump, onLongClick = { configure(l) })
                    .padding(14.dp, 10.dp)) {
                    Row {
                        Text(annotated, fontSize = 19.sp, lineHeight = 30.sp, fontFamily = FontFamily.Serif,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                            onTextLayout = { layout = it }, modifier = Modifier.weight(1f).pointerInput(l, annotated) {
                                detectTapGestures(onLongPress = { configure(l) }, onTap = { position ->
                                    val result = layout ?: return@detectTapGestures
                                    val cursor = result.getOffsetForPosition(position)
                                    val offset = listOf(cursor, cursor - 1).firstOrNull {
                                        it in annotated.indices && result.getBoundingBox(it).contains(position)
                                    }
                                    val word = offset?.let {
                                        annotated.getStringAnnotations("word", it, it + 1).firstOrNull()?.item
                                    }
                                    if (word == null) jump() else tap(word, l.textEn)
                                })
                            })
                        IconButton({ configure(l) }) {
                            Icon(Icons.Default.RepeatOne, "单句循环设置",
                                tint = if (repeating == l.startMs) palette.primary else palette.onSurfaceVariant)
                        }
                    }
                    if (mode == SubtitleMode.BILINGUAL && l.textZh.isNotBlank()) Text(l.textZh,
                        style = MaterialTheme.typography.bodyMedium, color = palette.onSurfaceVariant)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(formatDuration(l.startMs), style = MaterialTheme.typography.labelSmall, color = palette.primary)
                    }
                }
            }
        }
        if (!follow) FilledTonalButton({ follow = true }, Modifier.align(Alignment.BottomCenter)) { Text("回到当前句") }
    }
}
