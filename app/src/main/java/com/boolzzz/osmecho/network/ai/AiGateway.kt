package com.boolzzz.osmecho.network.ai

import com.boolzzz.osmecho.data.prefs.AppPreferences
import com.boolzzz.osmecho.data.prefs.AppSettings
import com.boolzzz.osmecho.data.prefs.LlmProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import android.os.SystemClock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request

class AiGateway(private val prefs: AppPreferences) {
    companion object {
        const val SUBTITLE_BATCH_SIZE = 60
    }

    internal val http = AiHttp()
    private val pacing = Mutex()
    private val nextRequest = mutableMapOf<LlmProvider, Long>()

    private suspend fun pace(provider: LlmProvider) = pacing.withLock {
        delay((nextRequest[provider] ?: 0L) - SystemClock.elapsedRealtime())
        nextRequest[provider] = SystemClock.elapsedRealtime() + if (provider == LlmProvider.GEMINI) 4_000L else 500L
    }

    private fun request(settings: AppSettings, url: String): Request.Builder {
        val key = settings.currentApiKey()
        if (key.isBlank() || key.any { it.code !in 33..126 }) throw AiError(AiError.Kind.UNAUTHORIZED)
        val builder = Request.Builder().url(url)
        return if (settings.activeProvider == LlmProvider.GEMINI) builder.header("x-goog-api-key", key)
        else builder.header("Authorization", "Bearer $key")
    }

    suspend fun listModels(settings: AppSettings): List<AiModel> = withContext(Dispatchers.IO) {
        val gemini = settings.activeProvider == LlmProvider.GEMINI
        val models = linkedMapOf<String, AiModel>()
        val seen = mutableSetOf<String>()
        var token = ""
        do {
            if (!seen.add(token)) throw AiError(AiError.Kind.PARSE, "模型列表分页重复")
            val url = "${settings.currentBaseUrl()}/models".toHttpUrl().newBuilder().apply {
                if (token.isNotEmpty()) addQueryParameter("pageToken", token)
            }.build()
            val page = http.send(request(settings, url.toString()).build()).json()
            for (entry in page.array(if (gemini) "models" else "data")) {
                val model = entry as? JsonObject ?: continue
                if (gemini && (model["supportedGenerationMethods"] as? JsonArray)
                        ?.contains(JsonPrimitive("generateContent")) != true) continue
                val id = if (gemini) model.string("name").removePrefix("models/") else model.string("id")
                if (id.isNotBlank()) models[id] = AiModel(id, model.string("displayName").ifBlank { id })
            }
            token = if (gemini) page.string("nextPageToken") else ""
        } while (token.isNotEmpty())
        if (models.isEmpty()) throw AiError(AiError.Kind.PARSE, "没有可用模型")
        prefs.cacheModels(settings, models.keys.toList())
        models.values.toList()
    }

    suspend fun testConnection(settings: AppSettings): ConnectionTestResult = try {
        val result = generate(settings, "Return only JSON.", """Return {"status":"ok"}""",
            objectSchema(mapOf("status" to "string")))
        if (!result.string("status").equals("ok", true)) throw AiError(AiError.Kind.PARSE)
        ConnectionTestResult(true, "连接成功，${settings.activeProvider.displayName} / ${settings.currentModel()} 可用")
    } catch (e: CancellationException) {
        throw e
    } catch (e: AiError) {
        ConnectionTestResult(false, e.kind.description, e.details, e)
    } catch (_: Exception) {
        ConnectionTestResult(false, "请检查 HTTPS 接口地址、密钥格式和模型名称")
    }

    suspend fun explainWordsBatch(settings: AppSettings, requests: List<WordRequest>): Map<String, WordExplanation> {
        val fields = listOf("id", "phonetic", "partOfSpeech", "shortDefEn", "vocabStyleBlurbEn",
            "usageNotesEn", "meaningZh", "aiSampleSentence")
        val rows = requests.map {
            buildJsonObject {
                put("id", it.id)
                put("lemma", it.lemma)
                put("context", it.context.take(1200))
            }
        }
        return aligned(settings, rows, "id", 12, VocabularyPrompts.EXPLAIN, fields) { row ->
            if (fields.any { (row[it] as? JsonPrimitive)?.isString != true || row.string(it).isBlank() }) null
            else WordExplanation(row.string("phonetic"), row.string("partOfSpeech"), row.string("shortDefEn"),
                row.string("vocabStyleBlurbEn"), row.string("usageNotesEn"), row.string("meaningZh"),
                row.string("aiSampleSentence"))
        }
    }

    suspend fun translateSubtitlesBatch(settings: AppSettings, items: List<SubtitleRequest>): Map<Long, String> {
        val rows = items.map { buildJsonObject { put("line_id", it.lineId.toString()); put("text", it.text) } }
        return aligned(settings, rows, "line_id", SUBTITLE_BATCH_SIZE, VocabularyPrompts.TRANSLATE,
            listOf("line_id", "textZh")) { row ->
            row.string("textZh").takeIf { it.isNotBlank() && (row["textZh"] as? JsonPrimitive)?.isString == true }
        }
            .mapKeys { it.key.toLong() }
    }

    // Never consume a duplicate or unknown ID. Only ask for missing records again.
    private suspend fun <T : Any> aligned(
        settings: AppSettings, rows: List<JsonObject>, id: String, batchSize: Int,
        system: String, fields: List<String>, decode: (JsonObject) -> T?
    ): Map<String, T> {
        val keys = rows.map { it.string(id) }
        require(keys.none { it.isBlank() } && keys.distinct().size == rows.size) { "输入 ID 为空或重复" }
        val result = linkedMapOf<String, T>()
        val schema = arraySchema("items", fields.associateWith { "string" })
        for (batch in rows.chunked(batchSize)) {
            var pending = batch
            for (attempt in 1..3) {
                pace(settings.activeProvider)
                val reply = generate(settings, system, JsonArray(pending).toString(), schema)
                val grouped = reply.array("items").filterIsInstance<JsonObject>().groupBy { it.string(id) }
                for (input in pending) {
                    val key = input.string(id)
                    val record = grouped[key]?.singleOrNull() ?: continue
                    decode(record)?.let { result[key] = it }
                }
                pending = pending.filterNot { result.containsKey(it.string(id)) }
                if (pending.isEmpty()) break
            }
            if (pending.isNotEmpty()) throw AiError(AiError.Kind.PARSE, "仍有 ${pending.size} 条结果缺失或重复")
        }
        return result
    }

    internal suspend fun generate(
        settings: AppSettings, system: String, prompt: String, schema: JsonObject, file: JsonObject? = null
    ): JsonObject = withContext(Dispatchers.IO) {
        val provider = settings.activeProvider
        val gemini = provider == LlmProvider.GEMINI
        val base = settings.currentBaseUrl()
        val model = settings.currentModel().trim().removePrefix("models/")
        val endpoint = if (gemini) "$base/models/$model:generateContent" else "$base/chat/completions"
        val firstLevel = if (provider == LlmProvider.DEEPSEEK) 1 else 2
        for (level in firstLevel downTo 0) {
            val payload = if (gemini) buildJsonObject {
                putJsonObject("systemInstruction") {
                    putJsonArray("parts") { addJsonObject { put("text", system) } }
                }
                putJsonArray("contents") {
                    addJsonObject {
                        put("role", "user")
                        putJsonArray("parts") {
                            if (file != null) addJsonObject { put("fileData", file) }
                            addJsonObject { put("text", prompt) }
                        }
                    }
                }
                if (level > 0) putJsonObject("generationConfig") {
                    put("responseMimeType", "application/json")
                    if (level == 2) put("responseJsonSchema", schema)
                }
            } else buildJsonObject {
                put("model", model)
                putJsonArray("messages") {
                    addJsonObject { put("role", "system"); put("content", system) }
                    addJsonObject { put("role", "user"); put("content", prompt) }
                }
                if (level > 0) putJsonObject("response_format") {
                    put("type", if (level == 2) "json_schema" else "json_object")
                    if (level == 2) putJsonObject("json_schema") {
                        put("name", "osmecho")
                        put("strict", true)
                        put("schema", schema)
                    }
                }
            }
            val response = try {
                http.send(request(settings, endpoint).post(payload.body()).build()).json()
            } catch (e: AiError) {
                if (level > 0 && e.kind == AiError.Kind.BAD_REQUEST) continue
                throw e
            }
            val output = if (gemini) {
                val candidate = response.array("candidates").firstOrNull() as? JsonObject
                val content = candidate?.get("content") as? JsonObject
                content?.array("parts")?.filterIsInstance<JsonObject>()
                    ?.filterNot { it.string("thought") == "true" }?.joinToString("") { it.string("text") }
            } else {
                val choice = response.array("choices").firstOrNull() as? JsonObject
                (choice?.get("message") as? JsonObject)?.string("content")
            }
            return@withContext parseObject(output.orEmpty())
        }
        throw AiError(AiError.Kind.BAD_REQUEST)
    }

    private fun objectSchema(fields: Map<String, String>) = buildJsonObject {
        put("type", "object")
        put("additionalProperties", false)
        putJsonObject("properties") {
            fields.forEach { (name, type) -> putJsonObject(name) { put("type", type) } }
        }
        put("required", JsonArray(fields.keys.map { JsonPrimitive(it) }))
    }

    internal fun arraySchema(name: String, fields: Map<String, String>) = buildJsonObject {
        put("type", "object")
        put("additionalProperties", false)
        putJsonObject("properties") {
            putJsonObject(name) {
                put("type", "array")
                put("items", objectSchema(fields))
            }
        }
        put("required", JsonArray(listOf(JsonPrimitive(name))))
    }
}
