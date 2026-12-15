package com.boolzzz.osmecho.network

import android.util.Base64
import com.boolzzz.osmecho.data.prefs.AppSettings
import com.boolzzz.osmecho.data.prefs.AsrProvider
import com.boolzzz.osmecho.data.prefs.LlmProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.util.concurrent.TimeUnit

@Serializable
data class VocabExplanationDto(
    val phonetic: String = "",
    val shortDefEn: String = "",
    val vocabStyleBlurbEn: String = "",
    val usageNotesEn: String = "",
    val meaningZh: String = "",
    val sampleSentence: String = ""
)

data class TranscriptSegment(
    val startMs: Long,
    val endMs: Long,
    val textEn: String,
    val textZh: String = ""
)

class LlmService {
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(180, TimeUnit.SECONDS)
        .writeTimeout(180, TimeUnit.SECONDS)
        .build()

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    suspend fun testConnection(settings: AppSettings): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val reply = completeText(
                settings = settings,
                systemPrompt = "You are a connectivity check assistant.",
                userPrompt = "Reply with exactly: OK"
            )
            "连接成功（${settings.activeProvider.displayName} / ${settings.currentModel()}）：${reply.take(60)}"
        }
    }

    suspend fun generateVocabExplanation(
        settings: AppSettings,
        word: String,
        contextSentence: String
    ): Result<VocabExplanationDto> = withContext(Dispatchers.IO) {
        runCatching {
            val systemPrompt = """
                You are an expert English lexicographer writing in the iconic, beloved style of Vocabulary.com.
                Your learner is a native Chinese speaker acquiring English through comprehensible input (Krashen & Steve Kaufmann).
                Write engaging, memorable, crystal-clear English-to-English explanations that feel like a witty, insightful teacher talking directly to you.
                Always respond with valid JSON ONLY (no markdown fences), matching this exact schema:
                {
                  "phonetic": "/IPA/",
                  "shortDefEn": "One crisp, easy-to-grasp English definition.",
                  "vocabStyleBlurbEn": "2-4 vivid, engaging, Vocabulary.com-style sentences explaining the core feeling, nuance, etymology or real-life picture of the word in clear natural English that sounds wonderful when read aloud.",
                  "usageNotesEn": "1-2 short sentences on common collocations or how it differs from similar words.",
                  "meaningZh": "简洁准确的中文释义（含词性，如 v. / n. / adj.）",
                  "sampleSentence": "One natural, memorable English example sentence."
                }
            """.trimIndent()

            val contextPart = if (contextSentence.isNotBlank()) {
                "\nThe learner encountered this word in this video sentence: \"$contextSentence\""
            } else ""

            val userPrompt = "Explain the English word: \"$word\".$contextPart"
            val raw = completeText(settings, systemPrompt, userPrompt)
            val cleaned = extractJsonObject(raw)
            json.decodeFromString(VocabExplanationDto.serializer(), cleaned)
        }
    }

    suspend fun translateSubtitlesBatch(
        settings: AppSettings,
        englishLines: List<String>
    ): Result<List<String>> = withContext(Dispatchers.IO) {
        runCatching {
            if (englishLines.isEmpty()) return@runCatching emptyList()
            val results = MutableList(englishLines.size) { "" }
            val batchSize = 25
            for (start in englishLines.indices step batchSize) {
                val end = minOf(start + batchSize, englishLines.size)
                val slice = englishLines.subList(start, end)
                val numbered = slice.mapIndexed { idx, line -> "${idx + 1}. $line" }.joinToString("\n")
                val systemPrompt = """
                    You are a natural subtitle translator translating English video subtitles into concise, idiomatic Simplified Chinese.
                    Return ONLY a JSON array of strings with the EXACT same number of items as the input lines, in the same order. No markdown fences.
                """.trimIndent()
                val userPrompt = "Translate these ${slice.size} subtitle lines into Chinese:\n$numbered"
                val raw = completeText(settings, systemPrompt, userPrompt)
                val arrStr = extractJsonArray(raw)
                val parsed = json.parseToJsonElement(arrStr).jsonArray
                for (i in slice.indices) {
                    results[start + i] = parsed.getOrNull(i)?.jsonPrimitive?.contentOrNull.orEmpty()
                }
            }
            results
        }
    }

    suspend fun transcribeAudio(
        settings: AppSettings,
        audioFile: File
    ): Result<List<TranscriptSegment>> = withContext(Dispatchers.IO) {
        runCatching {
            when (settings.asrProvider) {
                AsrProvider.GEMINI_AUDIO -> transcribeWithGemini(settings, audioFile)
                AsrProvider.OPENAI_WHISPER -> transcribeWithWhisper(
                    endpoint = "https://api.openai.com/v1/audio/transcriptions",
                    apiKey = settings.openaiApiKey.trim(),
                    model = "whisper-1",
                    audioFile = audioFile
                )
                AsrProvider.GROQ_WHISPER -> transcribeWithWhisper(
                    endpoint = "https://api.groq.com/openai/v1/audio/transcriptions",
                    apiKey = settings.groqApiKey.trim(),
                    model = "whisper-large-v3-turbo",
                    audioFile = audioFile
                )
            }
        }
    }

    private fun completeText(
        settings: AppSettings,
        systemPrompt: String,
        userPrompt: String
    ): String {
        val apiKey = settings.currentApiKey()
        require(apiKey.isNotBlank()) { "请先在「设置」中填写 ${settings.activeProvider.displayName} 的 API Key" }

        return if (settings.activeProvider == LlmProvider.GEMINI) {
            callGeminiText(apiKey, settings.currentModel(), systemPrompt, userPrompt)
        } else {
            callOpenAiCompatible(
                baseUrl = settings.currentBaseUrl(),
                apiKey = apiKey,
                model = settings.currentModel(),
                systemPrompt = systemPrompt,
                userPrompt = userPrompt
            )
        }
    }

    private fun callGeminiText(
        apiKey: String,
        model: String,
        systemPrompt: String,
        userPrompt: String
    ): String {
        val url = "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent?key=$apiKey"
        val payload = buildJsonObject {
            put("systemInstruction", buildJsonObject {
                put("parts", buildJsonArray {
                    add(buildJsonObject { put("text", systemPrompt) })
                })
            })
            put("contents", buildJsonArray {
                add(buildJsonObject {
                    put("role", "user")
                    put("parts", buildJsonArray {
                        add(buildJsonObject { put("text", userPrompt) })
                    })
                })
            })
            put("generationConfig", buildJsonObject {
                put("temperature", 0.5)
            })
        }

        val req = Request.Builder()
            .url(url)
            .post(payload.toString().toRequestBody(jsonMediaType))
            .build()

        client.newCall(req).execute().use { resp ->
            val bodyStr = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IllegalStateException("Gemini API 错误 (${resp.code}): ${bodyStr.take(300)}")
            }
            val root = json.parseToJsonElement(bodyStr).jsonObject
            val candidates = root["candidates"]?.jsonArray
            val text = candidates?.firstOrNull()
                ?.jsonObject?.get("content")?.jsonObject
                ?.get("parts")?.jsonArray?.firstOrNull()
                ?.jsonObject?.get("text")?.jsonPrimitive?.contentOrNull
            return text ?: throw IllegalStateException("Gemini 返回内容为空")
        }
    }

    private fun callOpenAiCompatible(
        baseUrl: String,
        apiKey: String,
        model: String,
        systemPrompt: String,
        userPrompt: String
    ): String {
        val url = "${baseUrl.trimEnd('/')}/chat/completions"
        val payload = buildJsonObject {
            put("model", model)
            put("temperature", 0.5)
            put("messages", buildJsonArray {
                add(buildJsonObject {
                    put("role", "system")
                    put("content", systemPrompt)
                })
                add(buildJsonObject {
                    put("role", "user")
                    put("content", userPrompt)
                })
            })
        }

        val req = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $apiKey")
            .post(payload.toString().toRequestBody(jsonMediaType))
            .build()

        client.newCall(req).execute().use { resp ->
            val bodyStr = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IllegalStateException("API 错误 (${resp.code}): ${bodyStr.take(300)}")
            }
            val root = json.parseToJsonElement(bodyStr).jsonObject
            val text = root["choices"]?.jsonArray?.firstOrNull()
                ?.jsonObject?.get("message")?.jsonObject
                ?.get("content")?.jsonPrimitive?.contentOrNull
            return text ?: throw IllegalStateException("模型返回内容为空")
        }
    }

    private fun transcribeWithGemini(
        settings: AppSettings,
        audioFile: File
    ): List<TranscriptSegment> {
        val apiKey = settings.geminiApiKey.trim()
        require(apiKey.isNotBlank()) { "使用 Gemini 音频转写需要先在「设置」填写 Gemini API Key" }
        val model = settings.geminiModel.ifBlank { LlmProvider.GEMINI.defaultModel }
        val mimeType = when (audioFile.extension.lowercase()) {
            "mp3" -> "audio/mp3"
            "wav" -> "audio/wav"
            "ogg", "opus" -> "audio/ogg"
            "webm" -> "audio/webm"
            else -> "audio/mp4"
        }

        val prompt = """
            Transcribe all English speech in this audio into natural sentence-level subtitle segments with accurate timestamps, and also provide a natural Simplified Chinese translation for each segment.
            Return ONLY a valid JSON array (no markdown fences) with items of the shape:
            [{"startSec": 0.0, "endSec": 3.5, "en": "English sentence", "zh": "中文翻译"}]
            Keep each segment concise (1 sentence, roughly 2 to 8 seconds).
        """.trimIndent()

        // Use Gemini Files API for larger files (> 12 MB), inline base64 for smaller files
        val filePart: JsonObject = if (audioFile.length() > 12L * 1024L * 1024L) {
            val fileUri = uploadToGeminiFilesApi(apiKey, audioFile, mimeType)
            buildJsonObject {
                put("fileData", buildJsonObject {
                    put("mimeType", mimeType)
                    put("fileUri", fileUri)
                })
            }
        } else {
            val b64 = Base64.encodeToString(audioFile.readBytes(), Base64.NO_WRAP)
            buildJsonObject {
                put("inlineData", buildJsonObject {
                    put("mimeType", mimeType)
                    put("data", b64)
                })
            }
        }

        val url = "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent?key=$apiKey"
        val payload = buildJsonObject {
            put("contents", buildJsonArray {
                add(buildJsonObject {
                    put("role", "user")
                    put("parts", buildJsonArray {
                        add(filePart)
                        add(buildJsonObject { put("text", prompt) })
                    })
                })
            })
            put("generationConfig", buildJsonObject {
                put("temperature", 0.2)
            })
        }

        val req = Request.Builder()
            .url(url)
            .post(payload.toString().toRequestBody(jsonMediaType))
            .build()

        client.newCall(req).execute().use { resp ->
            val bodyStr = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IllegalStateException("Gemini 音频转写失败 (${resp.code}): ${bodyStr.take(300)}")
            }
            val root = json.parseToJsonElement(bodyStr).jsonObject
            val text = root["candidates"]?.jsonArray?.firstOrNull()
                ?.jsonObject?.get("content")?.jsonObject
                ?.get("parts")?.jsonArray?.firstOrNull()
                ?.jsonObject?.get("text")?.jsonPrimitive?.contentOrNull
                ?: throw IllegalStateException("Gemini 音频转写结果为空")

            val arr = json.parseToJsonElement(extractJsonArray(text)).jsonArray
            return parseGeminiTranscriptArray(arr)
        }
    }

    private fun uploadToGeminiFilesApi(apiKey: String, file: File, mimeType: String): String {
        val uploadUrl = "https://generativelanguage.googleapis.com/upload/v1beta/files?uploadType=media&key=$apiKey"
        val req = Request.Builder()
            .url(uploadUrl)
            .header("X-Goog-Upload-Protocol", "raw")
            .header("Content-Type", mimeType)
            .post(file.asRequestBody(mimeType.toMediaType()))
            .build()

        client.newCall(req).execute().use { resp ->
            val bodyStr = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IllegalStateException("上传音频至 Gemini 失败 (${resp.code}): ${bodyStr.take(200)}")
            }
            val root = json.parseToJsonElement(bodyStr).jsonObject
            return root["file"]?.jsonObject?.get("uri")?.jsonPrimitive?.contentOrNull
                ?: throw IllegalStateException("无法获取 Gemini File URI")
        }
    }

    private fun parseGeminiTranscriptArray(arr: JsonArray): List<TranscriptSegment> {
        val out = mutableListOf<TranscriptSegment>()
        for (el in arr) {
            val obj = el.jsonObject
            val startSec = obj["startSec"]?.jsonPrimitive?.doubleOrNull
                ?: (obj["startMs"]?.jsonPrimitive?.longOrNull?.div(1000.0)) ?: 0.0
            val endSec = obj["endSec"]?.jsonPrimitive?.doubleOrNull
                ?: (obj["endMs"]?.jsonPrimitive?.longOrNull?.div(1000.0)) ?: (startSec + 3.0)
            val en = obj["en"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val zh = obj["zh"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            if (en.isNotBlank()) {
                out.add(
                    TranscriptSegment(
                        startMs = (startSec * 1000).toLong().coerceAtLeast(0L),
                        endMs = (endSec * 1000).toLong().coerceAtLeast((startSec * 1000).toLong() + 500L),
                        textEn = en,
                        textZh = zh
                    )
                )
            }
        }
        return out
    }

    private fun transcribeWithWhisper(
        endpoint: String,
        apiKey: String,
        model: String,
        audioFile: File
    ): List<TranscriptSegment> {
        require(apiKey.isNotBlank()) { "请先在「设置」填写 Whisper 对应的 API Key" }
        val multipart = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart(
                "file",
                audioFile.name,
                audioFile.asRequestBody("audio/mpeg".toMediaType())
            )
            .addFormDataPart("model", model)
            .addFormDataPart("language", "en")
            .addFormDataPart("response_format", "verbose_json")
            .build()

        val req = Request.Builder()
            .url(endpoint)
            .header("Authorization", "Bearer $apiKey")
            .post(multipart)
            .build()

        client.newCall(req).execute().use { resp ->
            val bodyStr = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IllegalStateException("Whisper 转写失败 (${resp.code}): ${bodyStr.take(300)}")
            }
            val root = json.parseToJsonElement(bodyStr).jsonObject
            val segments = root["segments"]?.jsonArray ?: return emptyList()
            return segments.mapNotNull { seg ->
                val obj = seg.jsonObject
                val start = obj["start"]?.jsonPrimitive?.doubleOrNull ?: return@mapNotNull null
                val end = obj["end"]?.jsonPrimitive?.doubleOrNull ?: (start + 3.0)
                val text = obj["text"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                if (text.isBlank()) null else TranscriptSegment(
                    startMs = (start * 1000).toLong(),
                    endMs = (end * 1000).toLong().coerceAtLeast((start * 1000).toLong() + 500L),
                    textEn = text
                )
            }
        }
    }

    private fun extractJsonObject(raw: String): String {
        val trimmed = raw.trim()
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        val first = trimmed.indexOf('{')
        val last = trimmed.lastIndexOf('}')
        if (first >= 0 && last > first) return trimmed.substring(first, last + 1)
        return trimmed
    }

    private fun extractJsonArray(raw: String): String {
        val trimmed = raw.trim()
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        val first = trimmed.indexOf('[')
        val last = trimmed.lastIndexOf(']')
        if (first >= 0 && last > first) return trimmed.substring(first, last + 1)
        return trimmed
    }
}
