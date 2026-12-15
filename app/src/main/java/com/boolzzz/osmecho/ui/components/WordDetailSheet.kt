package com.boolzzz.osmecho.ui.components

import android.content.Context
import android.net.Uri
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.boolzzz.osmecho.data.db.WordEntity
import com.boolzzz.osmecho.data.db.WordStatus
import com.boolzzz.osmecho.data.repo.OsmechoRepository
import kotlinx.coroutines.launch

fun openVocabularyCom(context: Context, word: String) {
    val uri = Uri.parse("https://www.vocabulary.com/dictionary/${Uri.encode(word.lowercase().trim())}")
    runCatching {
        CustomTabsIntent.Builder().setShowTitle(true).build().launchUrl(context, uri)
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun WordDetailBottomSheet(
    lemma: String,
    contextSentence: String = "",
    repository: OsmechoRepository,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = {
            repository.tts.stopSpeaking()
            onDismiss()
        },
        sheetState = sheetState
    ) {
        WordStudyCardContent(
            lemma = lemma,
            contextSentence = contextSentence,
            repository = repository,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp)
                .verticalScroll(rememberScrollState())
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun WordStudyCardContent(
    lemma: String,
    contextSentence: String = "",
    repository: OsmechoRepository,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val normalized = remember(lemma) { lemma.lowercase().trim() }

    val wordEntity by repository.observeWord(normalized).collectAsState(initial = null)
    val allGroups by repository.groupsFlow.collectAsState(initial = emptyList())
    val wordGroupIds by repository.observeGroupIdsForWord(normalized).collectAsState(initial = emptyList())

    var isLoadingAi by remember(normalized) { mutableStateOf(false) }
    var aiError by remember(normalized) { mutableStateOf<String?>(null) }
    var showChinese by remember(normalized) { mutableStateOf(false) }
    var showCreateGroupDialog by remember { mutableStateOf(false) }
    var newGroupName by remember { mutableStateOf("") }

    // Auto-fetch Vocabulary.com-style explanation if not yet cached locally
    LaunchedEffect(normalized, wordEntity?.hasAiExplanation) {
        val current = wordEntity
        if (current == null || !current.hasAiExplanation) {
            isLoadingAi = true
            aiError = null
            val res = repository.ensureWordExplanation(normalized, contextSentence)
            if (res.isFailure) {
                aiError = res.exceptionOrNull()?.message ?: "生成词解失败"
            }
            isLoadingAi = false
        }
    }

    val word = wordEntity ?: WordEntity(lemma = normalized, sampleSentence = contextSentence)

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // Header: Word + Phonetic + Pronounce Word Button
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = word.lemma,
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold
                )
                if (word.phonetic.isNotBlank()) {
                    Text(
                        text = word.phonetic,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilledTonalButton(
                    onClick = { scope.launch { repository.speakWord(word.lemma) } }
                ) {
                    Icon(Icons.Default.VolumeUp, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("读单词")
                }
                IconButton(
                    onClick = {
                        scope.launch {
                            isLoadingAi = true
                            aiError = null
                            val res = repository.ensureWordExplanation(
                                normalized,
                                contextSentence,
                                forceRegenerate = true
                            )
                            if (res.isFailure) aiError = res.exceptionOrNull()?.message
                            isLoadingAi = false
                        }
                    }
                ) {
                    Icon(Icons.Default.Refresh, contentDescription = "重新生成词解")
                }
            }
        }

        // LingQ 3-State Status Selector (No SRS, lightweight manual toggle)
        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
            val statuses = listOf(WordStatus.NEW, WordStatus.LEARNING, WordStatus.KNOWN)
            statuses.forEachIndexed { idx, status ->
                SegmentedButton(
                    selected = word.status == status,
                    onClick = { scope.launch { repository.setWordStatus(word.lemma, status) } },
                    shape = SegmentedButtonDefaults.itemShape(index = idx, count = statuses.size)
                ) {
                    Text(WordStatus.label(status))
                }
            }
        }

        // Vocabulary.com-Style English-to-English Explanation Card
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
            )
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Default.AutoAwesome,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            "英英深度词解",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    if (word.hasAiExplanation) {
                        FilledTonalButton(
                            onClick = { scope.launch { repository.speakExplanation(word) } }
                        ) {
                            Icon(Icons.Default.RecordVoiceOver, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("朗读英英解释")
                        }
                    }
                }

                when {
                    isLoadingAi -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.padding(vertical = 8.dp)
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                            Text("正在生成 Vocabulary.com 风格英英讲解...")
                        }
                    }
                    aiError != null && !word.hasAiExplanation -> {
                        Text(
                            text = aiError ?: "加载失败",
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                    word.hasAiExplanation -> {
                        if (word.shortDefEn.isNotBlank()) {
                            Text(
                                text = word.shortDefEn,
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        if (word.vocabStyleBlurbEn.isNotBlank()) {
                            Text(
                                text = word.vocabStyleBlurbEn,
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                        if (word.usageNotesEn.isNotBlank()) {
                            HorizontalDivider(modifier = Modifier.padding(vertical = 2.dp))
                            Text(
                                text = word.usageNotesEn,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }

        // Example sentence (from video context or AI)
        val displaySample = contextSentence.ifBlank { word.sampleSentence }
        if (displaySample.isNotBlank()) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text(
                        "语境例句",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = displaySample,
                        style = MaterialTheme.typography.bodyMedium,
                        fontStyle = FontStyle.Italic
                    )
                }
            }
        }

        // Chinese Meaning (Collapsible so user tries EN-EN first) + Vocabulary.com Direct Link
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(
                onClick = { showChinese = !showChinese },
                modifier = Modifier.weight(1f)
            ) {
                Icon(Icons.Default.Translate, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text(if (showChinese) "隐藏中文" else "查看中文释义")
            }
            Button(
                onClick = { openVocabularyCom(context, word.lemma) },
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.secondary)
            ) {
                Icon(Icons.Default.OpenInBrowser, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("Vocabulary.com")
            }
        }

        if (showChinese && word.meaningZh.isNotBlank()) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
            ) {
                Text(
                    text = word.meaningZh,
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.padding(12.dp)
                )
            }
        }

        // Custom Word Groups Assignment
        HorizontalDivider()
        Text(
            "加入学习分组",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            allGroups.forEach { group ->
                val isMember = group.id in wordGroupIds
                FilterChip(
                    selected = isMember,
                    onClick = {
                        scope.launch {
                            if (isMember) {
                                repository.removeWordFromGroup(group.id, word.lemma)
                            } else {
                                repository.addWordsToGroup(group.id, listOf(word.lemma))
                            }
                        }
                    },
                    label = { Text("${group.name} (${group.wordCount})") },
                    leadingIcon = if (isMember) {
                        { Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp)) }
                    } else null
                )
            }
            FilterChip(
                selected = false,
                onClick = { showCreateGroupDialog = true },
                label = { Text("新建分组") },
                leadingIcon = { Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp)) }
            )
        }
    }

    if (showCreateGroupDialog) {
        AlertDialog(
            onDismissRequest = { showCreateGroupDialog = false },
            title = { Text("新建学习分组") },
            text = {
                OutlinedTextField(
                    value = newGroupName,
                    onValueChange = { newGroupName = it },
                    label = { Text("分组名称（如：AI 访谈 / 播客生词）") },
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val name = newGroupName.trim()
                        if (name.isNotBlank()) {
                            scope.launch {
                                val gid = repository.createGroup(name)
                                repository.addWordsToGroup(gid, listOf(word.lemma))
                                newGroupName = ""
                                showCreateGroupDialog = false
                            }
                        }
                    }
                ) { Text("创建并加入") }
            },
            dismissButton = {
                TextButton(onClick = { showCreateGroupDialog = false }) { Text("取消") }
            }
        )
    }
}
