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

import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import com.boolzzz.osmecho.data.prefs.*
import com.boolzzz.osmecho.network.ai.*
import com.boolzzz.osmecho.ui.components.*
import java.io.File
import kotlinx.coroutines.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(repository: OsmechoRepository) {
    val loaded by repository.prefs.settingsFlow.collectAsState(initial = null)
    val settings = loaded ?: return
    var selected by remember { mutableStateOf<LlmProvider?>(null) }
    val provider = selected
    if (provider != null) {
        key(provider) { ProviderScreen(repository, settings.copy(activeProvider = provider)) { selected = null } }
        return
    }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val host = remember { SnackbarHostState() }
    var busy by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    var media by remember { mutableLongStateOf(0) }
    var speech by remember { mutableLongStateOf(0) }
    fun update(transform: (AppSettings) -> AppSettings) {
        scope.launch {
            try {
                repository.prefs.updateSettings(transform)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                host.showSnackbar("保存失败，请检查设备存储和密钥库")
            }
        }
    }
    fun task(action: suspend () -> String) {
        if (busy) return
        busy = true
        scope.launch {
            val result = try {
                withContext(Dispatchers.IO) { action() }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                "操作失败，请检查文件权限、网络或备份内容"
            } finally { busy = false }
            host.showSnackbar(result)
        }
    }
    LaunchedEffect(repository) {
        while (isActive) {
            media = withContext(Dispatchers.IO) {
                File(context.filesDir, "media").walkTopDown().filter { it.isFile }.sumOf { it.length() }
            }
            speech = repository.tts.getCacheSizeBytes()
            delay(2500)
        }
    }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) task {
            val json = repository.exportBackupJson()
            checkNotNull(context.contentResolver.openOutputStream(uri, "wt")).bufferedWriter().use { it.write(json) }
            "词库和分组已导出"
        }
    }
    val restore = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) task {
            val json = checkNotNull(context.contentResolver.openInputStream(uri)).bufferedReader().use { it.readText() }
            repository.importBackupJson(json).getOrThrow()
        }
    }

    Scaffold(topBar = { TopAppBar(title = { Text("设置") }) }, snackbarHost = { SnackbarHost(host) }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Paper {
                Text("AI 服务", style = MaterialTheme.typography.titleMedium)
                LlmProvider.entries.forEach { p ->
                    Row(Modifier.fillMaxWidth().clickable { selected = p }.padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text(p.displayName, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                        if (settings.activeProvider == p) Text("使用中", color = MaterialTheme.colorScheme.primary,
                            style = MaterialTheme.typography.labelMedium)
                        Icon(Icons.Default.ChevronRight, "配置")
                    }
                }
                HorizontalDivider()
                Expand("音频转写") {
                    AsrProvider.entries.forEach { a ->
                        TextButton({ update { it.copy(asrProvider = a) } }) {
                            Text((if (a == settings.asrProvider) "✓  " else "") + a.displayName)
                        }
                    }
                    if (settings.asrProvider == AsrProvider.GROQ_WHISPER) {
                        var groq by remember { mutableStateOf(settings.groqApiKey) }
                        SecretField(groq, "Groq API Key") { groq = it }
                        TextButton({ update { it.copy(groqApiKey = groq.trim()) } }) { Text("保存转写密钥") }
                    } else Text("使用对应服务商页面保存的密钥", style = MaterialTheme.typography.bodySmall)
                }
            }
            Paper {
                Text("学习与播放偏好", style = MaterialTheme.typography.titleMedium)
                Toggle("点词暂停", settings.pauseOnWordTap) { value -> update { it.copy(pauseOnWordTap = value) } }
                Toggle("关闭词卡后恢复播放", settings.resumeAfterWordSheet) { value -> update { it.copy(resumeAfterWordSheet = value) } }
                ActionStrip {
                    Text("默认字幕")
                    SubtitleMode.entries.forEach { mode ->
                        FilterChip(settings.defaultSubtitleMode == mode, { update { it.copy(defaultSubtitleMode = mode) } },
                            { Text(listOf("双语", "英文", "盲听")[mode.ordinal]) })
                    }
                }
                Expand("发音人和语速") {
                    EDGE_VOICE_OPTIONS.forEach { voice ->
                        TextButton({ update { it.copy(edgeVoice = voice.id) } }) {
                            Text((if (voice.id == settings.edgeVoice) "✓  " else "") + voice.label)
                        }
                    }
                    ActionStrip {
                        listOf("-20%", "-10%", "+0%", "+10%", "+20%").forEach { rate ->
                            FilterChip(settings.edgeRate == rate, { update { it.copy(edgeRate = rate) } }, { Text(rate) })
                        }
                    }
                    TextButton({ scope.launch { repository.tts.speak("Listen closely, one sentence at a time.",
                        settings.edgeVoice, settings.edgeRate) } }) { Text("试听") }
                }
            }
            Paper {
                Text("下载与存储", style = MaterialTheme.typography.titleMedium)
                Toggle("默认保留视频", settings.defaultSaveVideo) { value -> update { it.copy(defaultSaveVideo = value) } }
                Toggle("导入时自动翻译", settings.autoTranslateOnImport) { value -> update { it.copy(autoTranslateOnImport = value) } }
                HorizontalDivider()
                Text("本地媒体    ${Formatter.formatFileSize(context, media)}")
                Text("语音缓存    ${Formatter.formatFileSize(context, speech)}")
                TextButton({ confirm = true }, enabled = !busy && speech > 0) { Text("清理语音缓存") }
            }
            Paper {
                Text("数据与维护", style = MaterialTheme.typography.titleMedium)
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                TextButton({ task { repository.ingestion.updateYtDlp().getOrThrow() } }, enabled = !busy) { Text("在线更新 yt-dlp") }
                TextButton({ export.launch("Osmecho-backup.json") }, enabled = !busy) { Text("导出词库与分组") }
                TextButton({ restore.launch(arrayOf("application/json", "text/plain")) }, enabled = !busy) { Text("从备份恢复并合并") }
            }
        }
    }
    if (confirm) AlertDialog(onDismissRequest = { confirm = false }, title = { Text("清理语音缓存？") },
        text = { Text("离线包的语音也会删除，单词和释义会保留。") },
        confirmButton = { TextButton({
            confirm = false
            task { repository.clearSpeechCache(); "已清理语音缓存" }
        }) { Text("清理") } }, dismissButton = { TextButton({ confirm = false }) { Text("取消") } })
}

@Composable
private fun Toggle(label: String, checked: Boolean, change: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Switch(checked, change)
    }
}

@Composable
private fun Expand(label: String, content: @Composable () -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().clickable { expanded = !expanded }.padding(vertical = 10.dp)) {
        Text(label, Modifier.weight(1f), color = MaterialTheme.colorScheme.primary)
        Icon(if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore, null)
    }
    if (expanded) content()
}

@Composable
private fun SecretField(value: String, label: String, change: (String) -> Unit) {
    OutlinedTextField(value, change, Modifier.fillMaxWidth(), singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        visualTransformation = PasswordVisualTransformation(), label = { Text(label) })
}

private fun AppSettings.configured(p: LlmProvider, secret: String, model: String, url: String): AppSettings {
    val base = copy(activeProvider = p)
    return when (p) {
        LlmProvider.GEMINI -> base.copy(geminiApiKey = secret, geminiModel = model)
        LlmProvider.OPENAI -> base.copy(openaiApiKey = secret, openaiModel = model)
        LlmProvider.GROK -> base.copy(grokApiKey = secret, grokModel = model)
        LlmProvider.DEEPSEEK -> base.copy(deepseekApiKey = secret, deepseekModel = model)
        LlmProvider.CUSTOM -> base.copy(customApiKey = secret, customModel = model, customBaseUrl = url)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProviderScreen(repository: OsmechoRepository, saved: AppSettings, close: () -> Unit) {
    BackHandler(onBack = close)
    val provider = saved.activeProvider
    val scope = rememberCoroutineScope()
    var secret by remember { mutableStateOf(saved.currentApiKey()) }
    var model by remember { mutableStateOf(saved.currentModel()) }
    var url by remember { mutableStateOf(saved.currentBaseUrl()) }
    var models by remember(url) { mutableStateOf(if (url == saved.currentBaseUrl()) saved.availableModels() else emptyList()) }
    var menu by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<ConnectionTestResult?>(null) }
    val draft = saved.configured(provider, secret.trim(), model.trim(), url.trim())
    fun request(refresh: Boolean) {
        busy = true
        result = null
        scope.launch {
            try {
                if (refresh) {
                    models = repository.llm.listModels(draft).map { it.id }
                    menu = true
                } else result = repository.llm.testConnection(draft)
            } catch (e: CancellationException) {
                throw e
            } catch (e: AiError) {
                result = ConnectionTestResult(false, e.kind.description, e.details, e)
            } catch (_: Exception) {
                result = ConnectionTestResult(false, "请检查密钥和 HTTPS 接口地址")
            } finally { busy = false }
        }
    }
    Scaffold(topBar = {
        TopAppBar(title = { Text(provider.displayName, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            navigationIcon = { IconButton(close) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") } })
    }) { padding ->
        Column(Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).imePadding().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Paper {
                Text("接口与密钥", style = MaterialTheme.typography.titleMedium)
                if (provider == LlmProvider.CUSTOM) OutlinedTextField(url, { url = it; result = null },
                    Modifier.fillMaxWidth(), label = { Text("HTTPS Base URL") }, singleLine = true, enabled = !busy)
                SecretField(secret, "API Key") { if (!busy) { secret = it; result = null } }
                Text("仅保存在当前设备，返回前请保存。", style = MaterialTheme.typography.bodySmall)
            }
            Paper {
                Text("模型", style = MaterialTheme.typography.titleMedium)
                OutlinedTextField(model, { model = it; result = null }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text("模型 ID，可手动输入") }, enabled = !busy)
                TextButton({ menu = true }, enabled = models.isNotEmpty() && !busy) { Text("选择模型（${models.size}）") }
                OutlinedButton({ request(true) }, Modifier.fillMaxWidth(), enabled = !busy) { Text("刷新可用模型列表") }
            }
            Paper {
                Text("连接测试", style = MaterialTheme.typography.titleMedium)
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                result?.let { r ->
                    Text(r.message, color = if (r.success) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
                    if (r.error?.kind == AiError.Kind.NOT_FOUND) {
                        ActionStrip {
                            TextButton({ request(true) }) { Text("刷新模型") }
                            TextButton({
                                model = provider.suggestedModels.firstOrNull { it in models && it != model }
                                    ?: models.firstOrNull { it != model } ?: provider.defaultModel
                                result = null
                            }) { Text("切换推荐模型") }
                        }
                    }
                    if (r.details.isNotBlank()) Expand("查看技术详情") {
                        Text(r.details, style = MaterialTheme.typography.bodySmall)
                    }
                }
                TextButton({ request(false) }, enabled = !busy) { Text("测试当前配置") }
            }
            Button(enabled = !busy && model.isNotBlank(), modifier = Modifier.fillMaxWidth(), onClick = {
                busy = true
                scope.launch {
                    try {
                        repository.prefs.updateSettings { it.configured(provider, draft.currentApiKey(), draft.currentModel(), draft.currentBaseUrl()) }
                        close()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        result = ConnectionTestResult(false, "保存失败，请检查设备密钥库")
                    } finally { busy = false }
                }
            }) { Text("保存并启用") }
        }
    }
    if (menu) AlertDialog(onDismissRequest = { menu = false }, title = { Text("选择模型") },
        text = {
            LazyColumn(Modifier.heightIn(max = 380.dp)) {
                items(models) { id ->
                    Text(id, Modifier.fillMaxWidth().clickable { model = id; menu = false; result = null }.padding(vertical = 14.dp))
                }
            }
        }, confirmButton = { TextButton({ menu = false }) { Text("关闭") } })
}