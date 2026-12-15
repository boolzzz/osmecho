package com.boolzzz.osmecho.ui.components

import android.content.Context
import android.net.Uri
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import com.boolzzz.osmecho.ui.LocalClip
import com.boolzzz.osmecho.ui.screens.formatDuration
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


fun openVocabularyCom(context: Context, word: String) {
    val uri = Uri.parse("https://www.vocabulary.com/dictionary/${Uri.encode(word)}")
    runCatching { CustomTabsIntent.Builder().build().launchUrl(context, uri) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WordDetailBottomSheet(lemma: String, contextSentence: String, repository: OsmechoRepository,
    beforeJump: () -> Unit = {}, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = MaterialTheme.colorScheme.surface,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        WordStudyCardContent(lemma, contextSentence, repository,
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(22.dp, 4.dp, 22.dp, 30.dp),
            beforeJump)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WordStudyCardContent(lemma: String, contextSentence: String, repository: OsmechoRepository,
    modifier: Modifier = Modifier, beforeJump: () -> Unit = {}): Unit = key(lemma) {
    val context = LocalContext.current
    val jump = LocalClip.current
    val scope = rememberCoroutineScope()
    val word by remember { repository.observeWord(lemma) }.collectAsState(null)
    val groups by repository.groupsFlow.collectAsState(emptyList())
    val ids by remember { repository.observeGroupIdsForWord(lemma) }.collectAsState(emptyList())
    val occurrences by remember { repository.observeWordOccurrences(lemma) }.collectAsState(emptyList())
    val w = word ?: WordEntity(lemma)
    val example = w.aiSampleSentence.ifBlank { contextSentence.ifBlank { w.sampleSentence } }
    var zh by remember { mutableStateOf(false) }
    var limit by remember { mutableIntStateOf(4) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var newGroup by remember { mutableStateOf<String?>(null) }
    val colors = MaterialTheme.colorScheme
    suspend fun explain(force: Boolean) {
        busy = true
        error = repository.ensureWordExplanation(lemma, contextSentence, force).exceptionOrNull()?.message
        busy = false
    }
    LaunchedEffect(lemma) { explain(false) }
    DisposableEffect(lemma) { onDispose { repository.tts.stopSpeaking() } }

    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(lemma, fontSize = 30.sp, lineHeight = 38.sp, fontWeight = FontWeight.Bold)
                val pronunciation = listOf(w.phonetic, w.partOfSpeech).filter { it.isNotBlank() }.joinToString("   ·   ")
                if (pronunciation.isNotBlank()) Text(pronunciation, fontSize = 15.sp, color = colors.onSurfaceVariant)
            }
            FilledTonalIconButton(onClick = { scope.launch { repository.speakWord(lemma) } }) {
                Icon(Icons.Default.VolumeUp, "单词发音")
            }
        }
        ActionStrip {
            for (status in WordStatus.NEW..WordStatus.KNOWN) {
                FilterChip(w.status == status, { scope.launch { repository.setWordStatus(lemma, status) } },
                    label = { Text(WordStatus.label(status)) })
            }
        }
        HorizontalDivider()
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        error?.let { Text(it, color = colors.error, style = MaterialTheme.typography.bodyMedium) }
        if (contextSentence.isNotBlank() && contextSentence != example) {
            Text(contextSentence, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
        }
        if (w.shortDefEn.isNotBlank())
            Text(w.shortDefEn, fontSize = 18.sp, lineHeight = 27.sp, fontWeight = FontWeight.Medium)
        if (w.vocabStyleBlurbEn.isNotBlank()) {
            Text(w.vocabStyleBlurbEn, fontSize = 17.sp, lineHeight = 26.sp, fontFamily = FontFamily.Serif)
        }
        if (w.usageNotesEn.isNotBlank()) Text(w.usageNotesEn, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        if (w.hasAiExplanation) TextButton(onClick = { scope.launch { repository.speakExplanation(w) } }) {
            Icon(Icons.Default.RecordVoiceOver, null)
            Text("  朗读英英解释")
        }
        if (example.isNotBlank()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(example, Modifier.weight(1f), color = colors.primary, style = MaterialTheme.typography.bodyLarge)
                IconButton(onClick = { scope.launch { repository.speakExample(example) } }) {
                    Icon(Icons.Default.VolumeUp, "朗读例句")
                }
            }
        }
        if (w.meaningZh.isNotBlank()) {
            TextButton(onClick = { zh = !zh }) { Text(if (zh) "收起中文" else "查看中文辅助释义") }
            if (zh) Text(w.meaningZh)
        }
        if (occurrences.isNotEmpty()) {
            HorizontalDivider()
            Text("来自你的视频", style = MaterialTheme.typography.titleMedium)
            occurrences.take(limit).forEach { line ->
                Column(Modifier.fillMaxWidth().clickable {
                    repository.tts.stopSpeaking()
                    beforeJump()
                    jump(line.videoId, line.firstStartMs)
                }.padding(vertical = 6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.PlayCircle, null, tint = colors.primary, modifier = Modifier.size(18.dp))
                        Text("  ${formatDuration(line.firstStartMs)}  ·  ${line.videoTitle}",
                            style = MaterialTheme.typography.labelLarge, color = colors.primary,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Text(line.firstContextSentence, Modifier.padding(top = 5.dp))
                }
            }
            if (limit < occurrences.size) TextButton(onClick = { limit += 8 }) { Text("查看更多原句") }
        }
        HorizontalDivider()
        Text("我的词单", style = MaterialTheme.typography.titleMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            groups.forEach { g ->
                FilterChip(g.id in ids, { scope.launch {
                    if (g.id in ids) repository.removeWordFromGroup(g.id, lemma)
                    else repository.addWordsToGroup(g.id, listOf(lemma))
                } }, label = { Text(g.name) })
            }
            AssistChip({ newGroup = "" }, { Text("＋ 新建分组") })
        }
        OutlinedButton(onClick = { scope.launch { explain(true) } }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
            Text("结合当前语境重新解释")
        }
        TextButton(onClick = { openVocabularyCom(context, lemma) }, modifier = Modifier.fillMaxWidth()) {
            Text("Vocabulary.com  ↗")
        }
    }
    newGroup?.let { name ->
        AlertDialog(onDismissRequest = { newGroup = null }, title = { Text("新建词单") },
            text = { OutlinedTextField(name, { newGroup = it }, singleLine = true) },
            confirmButton = { TextButton(enabled = name.isNotBlank(), onClick = {
                newGroup = null
                scope.launch { repository.addWordsToGroup(repository.createGroup(name), listOf(lemma)) }
            }) { Text("创建并加入") } })
    }
}