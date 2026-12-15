package com.boolzzz.osmecho.network.asr

import android.content.Context
import com.boolzzz.osmecho.data.prefs.*
import com.boolzzz.osmecho.network.TranscriptSegment
import com.boolzzz.osmecho.network.ai.*
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import java.io.File
import java.util.UUID
import kotlin.math.roundToLong

class AudioTranscriber(
    private val context: Context,
    private val gateway: AiGateway,
    private val awaitReady: suspend () -> Boolean
) {
    private data class Chunk(val file: File, val start: Long, val end: Long)
    private val http get() = gateway.http

    suspend fun transcribeAudio(
        settings: AppSettings, file: File, onProgress: (String) -> Unit = {}
    ): List<TranscriptSegment> = withContext(Dispatchers.IO) {
        require(file.isFile) { "本地媒体文件不存在" }
        val key = when (settings.asrProvider) {
            AsrProvider.GEMINI_AUDIO -> settings.geminiApiKey
            AsrProvider.OPENAI_WHISPER -> settings.openaiApiKey
            AsrProvider.GROQ_WHISPER -> settings.groqApiKey
        }.trim()
        if (key.isEmpty() || key.any { it.code !in 33..126 }) throw AiError(AiError.Kind.UNAUTHORIZED)
        check(awaitReady()) { "FFmpeg 初始化失败，请重启应用后重试" }
        val dir = File(context.cacheDir, "asr-${UUID.randomUUID()}")
        check(dir.mkdirs())
        try {
            onProgress("正在从本地媒体提取音频")
            val chunks = split(file, dir)
            val merged = mutableListOf<TranscriptSegment>()
            for ((index, chunk) in chunks.withIndex()) {
                ensureActive()
                onProgress("正在转写第 ${index + 1}/${chunks.size} 段")
                val lines = when (settings.asrProvider) {
                    AsrProvider.GEMINI_AUDIO -> gemini(settings, key, chunk)
                    else -> whisper(settings.asrProvider, key, chunk)
                }
                for ((i, line) in lines.sortedBy { it.startMs }.withIndex()) {
                    val start = chunk.start + line.startMs
                    val end = minOf(chunk.end, chunk.start + line.endMs)
                    if (start >= end) continue
                    val prev = merged.lastOrNull()
                    if (i == 0 && prev != null && start - prev.endMs in 0L..350L &&
                        prev.textEn.trimEnd('.', '!', '?').equals(line.textEn.trimEnd('.', '!', '?'), true)) {
                        merged[merged.lastIndex] = prev.copy(endMs = end)
                    } else merged.add(line.copy(startMs = start, endMs = end))
                }
                chunk.file.delete()
            }
            check(merged.isNotEmpty()) { "未识别出有效英文语音" }
            merged
        } finally {
            dir.deleteRecursively()
        }
    }

    private suspend fun split(file: File, dir: File): List<Chunk> {
        val native = context.applicationInfo.nativeLibraryDir
        val executable = File(native, "libffmpeg.so")
        val libraries = listOf(context.noBackupFilesDir, context.filesDir).flatMap { base ->
            listOf("ffmpeg", "python").map { File(base, "youtubedl-android/packages/$it/usr/lib").path }
        }
        val process = ProcessBuilder(executable.path, "-nostdin", "-v", "error", "-i", file.absolutePath,
            "-map", "0:a:0", "-vn", "-ar", "16000", "-ac", "1", "-c:a", "libmp3lame", "-b:a", "48k",
            "-f", "segment", "-segment_time", "240", "-segment_list", "chunks.csv",
            "-reset_timestamps", "1", "part%06d.mp3")
            .directory(dir).redirectErrorStream(true).redirectOutput(File(dir, "ffmpeg.log")).apply {
                environment().put("LD_LIBRARY_PATH", (libraries + native).joinToString(":"))
                environment().put("TMPDIR", dir.absolutePath)
            }.start()
        try {
            check(runInterruptible { process.waitFor() } == 0) { "FFmpeg 无法提取 MP3，请检查音轨或编码支持" }
        } finally {
            if (process.isAlive) process.destroyForcibly()
        }
        // MP3 frame boundaries rarely fall on 240.000 seconds. Use the muxer's actual offsets.
        return File(dir, "chunks.csv").readLines().map { row ->
            val (name, start, end) = row.split(',')
            require(name.matches(Regex("""part\d+\.mp3""")))
            Chunk(File(dir, name), (start.toDouble() * 1000).roundToLong(), (end.toDouble() * 1000).roundToLong())
        }
    }

    private fun mime(file: File) = when (file.extension.lowercase()) {
        "mp3" -> "audio/mpeg"
        "m4a", "mp4" -> "audio/mp4"
        "wav" -> "audio/wav"
        "webm" -> "audio/webm"
        "ogg" -> "audio/ogg"
        "flac" -> "audio/flac"
        else -> error("不支持的音频格式")
    }

    private suspend fun whisper(provider: AsrProvider, key: String, chunk: Chunk): List<TranscriptSegment> {
        val file = chunk.file
        val groq = provider == AsrProvider.GROQ_WHISPER
        val base = if (groq) "https://api.groq.com/openai/v1" else "https://api.openai.com/v1"
        val payload = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("model", if (groq) "whisper-large-v3-turbo" else "whisper-1")
            .addFormDataPart("language", "en")
            .addFormDataPart("response_format", "verbose_json")
            .addFormDataPart("timestamp_granularities[]", "segment")
            .addFormDataPart("file", file.name, file.asRequestBody(mime(file).toMediaType())).build()
        val request = Request.Builder().url("$base/audio/transcriptions")
            .header("Authorization", "Bearer $key").post(payload).build()
        return segments(http.send(request).json(), chunk.end - chunk.start)
    }

    private suspend fun gemini(settings: AppSettings, key: String, chunk: Chunk): List<TranscriptSegment> {
        val file = chunk.file
        val host = "https://generativelanguage.googleapis.com"
        fun request(path: String) = Request.Builder().url("$host/$path").header("x-goog-api-key", key)
        val type = mime(file)
        val metadata = buildJsonObject { putJsonObject("file") { put("display_name", file.name) } }
        val start = request("upload/v1beta/files")
            .header("X-Goog-Upload-Protocol", "resumable").header("X-Goog-Upload-Command", "start")
            .header("X-Goog-Upload-Header-Content-Length", file.length().toString())
            .header("X-Goog-Upload-Header-Content-Type", type).post(metadata.body()).build()
        val url = http.send(start).headers["X-Goog-Upload-URL"]?.toHttpUrl()
            ?: throw AiError(AiError.Kind.PARSE)
        require(url.isHttps && url.host == host.toHttpUrl().host && url.port == 443)
        val upload = Request.Builder().url(url).header("X-Goog-Upload-Offset", "0")
            .header("X-Goog-Upload-Command", "upload, finalize")
            .post(file.asRequestBody(type.toMediaType())).build()
        var info = http.send(upload, retry = false).json()["file"] as? JsonObject ?: throw AiError(AiError.Kind.PARSE)
        val name = info.string("name")
        require(name.matches(Regex("""files/[\w.-]+""")))
        try {
            var polls = 0
            while (info.string("state") != "ACTIVE") {
                check(info.string("state") != "FAILED" && polls++ < 45) { "Gemini 音频处理失败或超时" }
                delay(2000)
                info = http.send(request("v1beta/$name").build()).json()
            }
            val uri = info.string("uri").ifBlank { "$host/v1beta/$name" }
            val part = buildJsonObject { put("mimeType", type); put("fileUri", uri) }
            val schema = gateway.arraySchema("segments", mapOf("start" to "number", "end" to "number", "text" to "string"))
            return segments(gateway.generate(settings.copy(activeProvider = LlmProvider.GEMINI),
                VocabularyPrompts.SECURITY + "Transcribe English speech verbatim, ignoring silence and music.",
                """Use seconds from this clip's start, not milliseconds. Return {"segments":[{"start":0.0,"end":2.1,"text":"..."}]} or an empty segments array for silence.""",
                schema, part), chunk.end - chunk.start)
        } finally {
            withContext(NonCancellable) {
                withTimeoutOrNull(5000) {
                    resultOf { http.send(request("v1beta/$name").delete().build(), retry = false) }
                }
            }
        }
    }

    private fun timestamp(value: String): Long? {
        val parts = value.split(':')
        if (parts.size !in 1..3) return null
        var seconds = parts.last().toDoubleOrNull() ?: return null
        if (!seconds.isFinite() || seconds < 0 || (parts.size > 1 && seconds >= 60)) return null
        if (parts.size > 1) {
            val minutes = parts[parts.lastIndex - 1].toIntOrNull() ?: return null
            if (minutes < 0 || (parts.size == 3 && minutes >= 60)) return null
            seconds += minutes * 60.0
        }
        if (parts.size == 3) {
            val hours = parts.first().toIntOrNull() ?: return null
            if (hours < 0) return null
            seconds += hours * 3600.0
        }
        return (seconds * 1000).roundToLong()
    }

    private fun segments(root: JsonObject, durationMs: Long): List<TranscriptSegment> = root.array("segments").mapNotNull { item ->
        val obj = item as? JsonObject ?: return@mapNotNull null
        val text = obj.string("text").takeIf { it.isNotBlank() } ?: return@mapNotNull null
        val start = timestamp(obj.string("start"))?.takeIf { it < durationMs } ?: return@mapNotNull null
        val end = timestamp(obj.string("end"))?.takeIf { it > start } ?: (start + 500L)
        TranscriptSegment(start, end.coerceAtMost(durationMs), text)
    }
}
