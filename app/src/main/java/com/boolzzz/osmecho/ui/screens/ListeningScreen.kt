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

import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.style.TextAlign
import com.boolzzz.osmecho.player.*
import com.boolzzz.osmecho.ui.components.ActionStrip
import com.boolzzz.osmecho.ui.components.Paper

@Composable
fun ListeningScreen(control: PlayerController, session: Listening, handleBack: Boolean = true, close: () -> Unit) {
    BackHandler(enabled = handleBack, onBack = close)
    val state by control.state.collectAsState()
    val player = control.mediaPlayer
    val options = session.options
    val word = session.words[session.index]
    val colors = MaterialTheme.colorScheme
    fun change(next: ListenOptions) {
        if (next.word || next.short || next.full || next.example)
            control.listen(session.group, session.words, next, session.index, state.isPlaying)
    }

    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.background(Brush.verticalGradient(listOf(colors.primaryContainer, colors.background)))
            .safeDrawingPadding().verticalScroll(rememberScrollState()).padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(close) { Icon(Icons.Default.KeyboardArrowDown, "收起，后台继续") }
                Text("听词模式  ·  ${session.index + 1} / ${session.words.size}", Modifier.weight(1f),
                    textAlign = TextAlign.Center, style = MaterialTheme.typography.titleMedium)
                IconButton({ player?.shuffleModeEnabled = !state.shuffle }) {
                    Icon(Icons.Default.Shuffle, "随机顺序", tint = if (state.shuffle) colors.primary else colors.outline)
                }
            }
            Spacer(Modifier.height(18.dp))
            Text(word.lemma, fontWeight = FontWeight.Bold, fontSize = 42.sp, lineHeight = 50.sp,
                textAlign = TextAlign.Center)
            Text(word.phonetic, color = colors.onSurfaceVariant)
            Text(word.shortDefEn.ifBlank { "暂无短释义，可下载离线学习包补全" }, textAlign = TextAlign.Center,
                style = MaterialTheme.typography.titleLarge)
            if (session.loading) LinearProgressIndicator()
            state.error?.let {
                Text(it, color = colors.error)
                TextButton({ control.listen(session.group, session.words, options, session.index) }) { Text("重试") }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically) {
                IconButton({ player?.seekToPreviousMediaItem() }, enabled = player?.hasPreviousMediaItem() == true) {
                    Icon(Icons.Default.SkipPrevious, "上一词", Modifier.size(36.dp))
                }
                FilledIconButton(control::togglePlayPause, Modifier.size(72.dp)) {
                    Icon(if (state.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, "播放或暂停", Modifier.size(40.dp))
                }
                IconButton({ player?.seekToNextMediaItem() }, enabled = player?.hasNextMediaItem() == true) {
                    Icon(Icons.Default.SkipNext, "下一词", Modifier.size(36.dp))
                }
            }
            Paper {
                Text("朗读内容", style = MaterialTheme.typography.titleMedium)
                ActionStrip {
                    FilterChip(options.word, { change(options.copy(word = !options.word)) }, { Text("单词") })
                    FilterChip(options.short, { change(options.copy(short = !options.short)) }, { Text("短释义") })
                    FilterChip(options.full, { change(options.copy(full = !options.full)) }, { Text("完整英英解释") })
                    FilterChip(options.example, { change(options.copy(example = !options.example)) }, { Text("例句") })
                }
                ActionStrip {
                    Text("单词重复")
                    for (n in 1..3) FilterChip(n == options.repeats,
                        { change(options.copy(repeats = n)) }, { Text("$n 次") })
                }
                ActionStrip {
                    Text("词间停顿")
                    for (n in 1..3) FilterChip(n == options.pause,
                        { change(options.copy(pause = n)) }, { Text("$n 秒") })
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("随机顺序", Modifier.weight(1f))
                    Switch(state.shuffle, { player?.shuffleModeEnabled = it })
                }
            }
            Text("收起或锁屏后继续播放", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        }
    }
}