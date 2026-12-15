package com.boolzzz.osmecho.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.boolzzz.osmecho.data.prefs.AppSettings
import com.boolzzz.osmecho.data.prefs.AsrProvider
import com.boolzzz.osmecho.data.prefs.EDGE_VOICE_OPTIONS
import com.boolzzz.osmecho.data.prefs.LlmProvider
import com.boolzzz.osmecho.data.repo.OsmechoRepository
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(repository: OsmechoRepository) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings by repository.prefs.settingsFlow.collectAsState(initial = AppSettings())

    var showApiKey by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var isBusy by remember { mutableStateOf(false) }
    var cacheBytes by remember { mutableLongStateOf(repository.tts.getCacheSizeBytes()) }

    val exportBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) {
            scope.launch {
                runCatching {
                    val jsonText = repository.exportBackupJson()
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(jsonText.toByteArray(Charsets.UTF_8))
                    }
                }.onSuccess {
                    statusMessage = "词库与自定义分组备份导出成功！"
                }.onFailure {
                    statusMessage = "导出失败：${it.message}"
                }
            }
        }
    }

    val importBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val res = runCatching {
                    val text = context.contentResolver.openInputStream(uri)
                        ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                    repository.importBackupJson(text).getOrThrow()
                }
                statusMessage = res.fold(
                    onSuccess = { it },
                    onFailure = { "导入备份失败：${it.message}" }
                )
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(title = { Text("设置与接口", fontWeight = FontWeight.Bold) })
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            statusMessage?.let { msg ->
                Card(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }

            // Section 1: LLM Provider Config (Gemini / GPT / Grok / DeepSeek / Custom)
            SectionCard(title = "AI 大模型接口（词解与字幕翻译）") {
                Text(
                    "选择你当前想用的服务商，各家 API Key 会独立保存，随时一键切换。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    LlmProvider.entries.forEach { provider ->
                        FilterChip(
                            selected = settings.activeProvider == provider,
                            onClick = {
                                scope.launch {
                                    repository.prefs.updateSettings { it.copy(activeProvider = provider) }
                                }
                            },
                            label = { Text(provider.name) }
                        )
                    }
                }

                Text(
                    text = "当前服务商：${settings.activeProvider.displayName}",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary
                )

                if (settings.activeProvider == LlmProvider.CUSTOM) {
                    OutlinedTextField(
                        value = settings.customBaseUrl,
                        onValueChange = { v ->
                            scope.launch { repository.prefs.updateSettings { it.copy(customBaseUrl = v) } }
                        },
                        label = { Text("自定义 Base URL (例如 https://.../v1)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                OutlinedTextField(
                    value = settings.currentApiKey(),
                    onValueChange = { key ->
                        scope.launch {
                            repository.prefs.updateSettings { s ->
                                when (s.activeProvider) {
                                    LlmProvider.GEMINI -> s.copy(geminiApiKey = key)
                                    LlmProvider.OPENAI -> s.copy(openaiApiKey = key)
                                    LlmProvider.GROK -> s.copy(grokApiKey = key)
                                    LlmProvider.DEEPSEEK -> s.copy(deepseekApiKey = key)
                                    LlmProvider.CUSTOM -> s.copy(customApiKey = key)
                                }
                            }
                        }
                    },
                    label = { Text("${settings.activeProvider.name} API Key") },
                    singleLine = true,
                    visualTransformation = if (showApiKey) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { showApiKey = !showApiKey }) {
                            Icon(
                                imageVector = if (showApiKey) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                contentDescription = "显示/隐藏 Key"
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = settings.currentModel(),
                    onValueChange = { model ->
                        scope.launch {
                            repository.prefs.updateSettings { s ->
                                when (s.activeProvider) {
                                    LlmProvider.GEMINI -> s.copy(geminiModel = model)
                                    LlmProvider.OPENAI -> s.copy(openaiModel = model)
                                    LlmProvider.GROK -> s.copy(grokModel = model)
                                    LlmProvider.DEEPSEEK -> s.copy(deepseekModel = model)
                                    LlmProvider.CUSTOM -> s.copy(customModel = model)
                                }
                            }
                        }
                    },
                    label = { Text("模型名称 (Model ID)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                if (settings.activeProvider.suggestedModels.isNotEmpty()) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        settings.activeProvider.suggestedModels.forEach { preset ->
                            FilterChip(
                                selected = settings.currentModel() == preset,
                                onClick = {
                                    scope.launch {
                                        repository.prefs.updateSettings { s ->
                                            when (s.activeProvider) {
                                                LlmProvider.GEMINI -> s.copy(geminiModel = preset)
                                                LlmProvider.OPENAI -> s.copy(openaiModel = preset)
                                                LlmProvider.GROK -> s.copy(grokModel = preset)
                                                LlmProvider.DEEPSEEK -> s.copy(deepseekModel = preset)
                                                LlmProvider.CUSTOM -> s.copy(customModel = preset)
                                            }
                                        }
                                    }
                                },
                                label = { Text(preset, style = MaterialTheme.typography.labelSmall) }
                            )
                        }
                    }
                }

                Button(
                    enabled = !isBusy,
                    onClick = {
                        scope.launch {
                            isBusy = true
                            statusMessage = "正在测试 ${settings.activeProvider.displayName} 连接..."
                            val res = repository.llm.testConnection(settings)
                            isBusy = false
                            statusMessage = res.fold(
                                onSuccess = { it },
                                onFailure = { "连接失败：${it.message}" }
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (isBusy) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                    } else {
                        Icon(Icons.Default.CheckCircle, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                    }
                    Text("测试当前 API 连接")
                }
            }

            // Section 2: No-Subtitle AI Transcription Engine
            SectionCard(title = "无字幕语音转写引擎 (ASR)") {
                Text(
                    "当 B站 / X / YouTube 视频没有自带英文字幕时，自动调用此引擎生成带时间轴字幕。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                AsrProvider.entries.forEach { asr ->
                    FilterChip(
                        selected = settings.asrProvider == asr,
                        onClick = {
                            scope.launch { repository.prefs.updateSettings { it.copy(asrProvider = asr) } }
                        },
                        label = { Text(asr.displayName) }
                    )
                }
                if (settings.asrProvider == AsrProvider.GROQ_WHISPER) {
                    OutlinedTextField(
                        value = settings.groqApiKey,
                        onValueChange = { k ->
                            scope.launch { repository.prefs.updateSettings { it.copy(groqApiKey = k) } }
                        },
                        label = { Text("Groq API Key (console.groq.com 免费申请)") },
                        singleLine = true,
                        visualTransformation = if (showApiKey) VisualTransformation.None else PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            // Section 3: Edge-TTS Natural Voices & Offline Cache
            SectionCard(title = "真人感语音朗读 (Edge-TTS 离线缓存)") {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    EDGE_VOICE_OPTIONS.forEach { opt ->
                        FilterChip(
                            selected = settings.edgeVoice == opt.id,
                            onClick = {
                                scope.launch { repository.prefs.updateSettings { it.copy(edgeVoice = opt.id) } }
                            },
                            label = { Text(opt.label, style = MaterialTheme.typography.labelSmall) }
                        )
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("朗读语速：", style = MaterialTheme.typography.bodySmall)
                    listOf("-15%" to "慢速", "+0%" to "正常", "+10%" to "稍快").forEach { (rateVal, label) ->
                        FilterChip(
                            selected = settings.edgeRate == rateVal,
                            onClick = {
                                scope.launch { repository.prefs.updateSettings { it.copy(edgeRate = rateVal) } }
                            },
                            label = { Text(label) }
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilledTonalButton(
                        onClick = {
                            scope.launch {
                                repository.tts.speak(
                                    text = "Osmosis is how you naturally absorb English through compelling, comprehensible input.",
                                    voice = settings.edgeVoice,
                                    rate = settings.edgeRate,
                                    cacheKeyPrefix = "preview"
                                )
                                cacheBytes = repository.tts.getCacheSizeBytes()
                            }
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.VolumeUp, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("试听音色")
                    }
                    OutlinedButton(
                        onClick = {
                            repository.tts.clearCache()
                            cacheBytes = repository.tts.getCacheSizeBytes()
                            statusMessage = "已清理离线朗读音频缓存"
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.DeleteSweep, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("清缓存 (${String.format("%.1f", cacheBytes / 1024f / 1024f)}MB)")
                    }
                }
            }

            // Section 4: Import Preferences
            SectionCard(title = "导入偏好") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("默认保留轻量视频（关闭则默认纯音频）", modifier = Modifier.weight(1f))
                    Switch(
                        checked = settings.defaultSaveVideo,
                        onCheckedChange = { v ->
                            scope.launch { repository.prefs.updateSettings { it.copy(defaultSaveVideo = v) } }
                        }
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("导入视频时自动 AI 生成中文字幕", modifier = Modifier.weight(1f))
                    Switch(
                        checked = settings.autoTranslateOnImport,
                        onCheckedChange = { v ->
                            scope.launch { repository.prefs.updateSettings { it.copy(autoTranslateOnImport = v) } }
                        }
                    )
                }
            }

            // Section 5: yt-dlp Kernel & JSON Data Backup
            SectionCard(title = "下载内核与词库备份") {
                FilledTonalButton(
                    enabled = !isBusy,
                    onClick = {
                        scope.launch {
                            isBusy = true
                            statusMessage = "正在检查并更新内置 yt-dlp..."
                            val res = repository.ingestion.updateYtDlp()
                            isBusy = false
                            statusMessage = res.fold(
                                onSuccess = { it },
                                onFailure = { "更新失败：${it.message}" }
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("在线更新内置 yt-dlp（防 B站/YouTube/X 改版）")
                }

                HorizontalDivider()

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = { exportBackupLauncher.launch("osmecho_vocab_backup.json") },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.Backup, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("导出词库备份")
                    }
                    OutlinedButton(
                        onClick = { importBackupLauncher.launch(arrayOf("application/json", "*/*")) },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.Restore, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("恢复备份")
                    }
                }
            }

            Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
private fun SectionCard(
    title: String,
    content: @Composable () -> Unit
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
            content()
        }
    }
}
