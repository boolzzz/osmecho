package com.boolzzz.osmecho.network

import android.content.Context
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString

class EdgeTtsService(private val context: Context) {

    companion object {
        private const val TRUSTED_CLIENT_TOKEN = "6A5AA1D4EAFF4E9FB37E23D68491D6F4"
        private const val SEC_MS_GEC_VERSION = "1-130.0.2849.68"
        private const val WIN_EPOCH_SECONDS = 11644473600L
        private const val BASE_WSS =
            "wss://speech.platform.bing.com/consumer/speech/synthesize/readaloud/edge/v1"
    }

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .build()

    @Volatile
    private var clockSkewSeconds: Long = 0L

    private var mediaPlayer: MediaPlayer? = null
    private var androidTts: TextToSpeech? = null
    @Volatile
    private var androidTtsReady: Boolean = false

    private val cacheDir: File by lazy {
        File(context.filesDir, "tts_cache").apply { mkdirs() }
    }

    init {
        androidTts = TextToSpeech(context.applicationContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                androidTts?.language = Locale.US
                androidTtsReady = true
            }
        }
    }

    private val sequence = AtomicLong()
    private val handler = Handler(Looper.getMainLooper())
    private val fileLocks = Array(32) { Mutex() }
    private val cacheLock = Mutex()
    private val cacheGeneration = AtomicLong()

    suspend fun getCacheSizeBytes(): Long = withContext(Dispatchers.IO) {
        cacheDir.listFiles().orEmpty().sumOf { it.length() }
    }

    suspend fun clearCache() = withContext(Dispatchers.IO) {
        cacheLock.withLock {
            cacheGeneration.incrementAndGet()
            cacheDir.listFiles().orEmpty().forEach { it.delete() }
        }
    }

    fun validCachePath(path: String?): String? {
        val file = path?.let { runCatching { File(it).canonicalFile }.getOrNull() } ?: return null
        return file.takeIf { it.parentFile == cacheDir.canonicalFile && it.isFile && it.length() > 256 }?.path
    }

    private fun releasePlayer() {
        mediaPlayer?.release()
        mediaPlayer = null
        androidTts?.stop()
    }

    fun beginPlayback(): Long {
        val ticket = sequence.incrementAndGet()
        if (Looper.myLooper() == Looper.getMainLooper()) releasePlayer()
        else handler.post { if (sequence.get() == ticket) releasePlayer() }
        return ticket
    }

    fun stopSpeaking() { beginPlayback() }

    suspend fun speak(
        text: String,
        voice: String,
        rate: String = "+0%",
        cacheKeyPrefix: String = "tts",
        ticket: Long = beginPlayback()
    ): String? {
        if (text.isBlank() || sequence.get() != ticket) return null
        val path = preCache(text, voice, rate, cacheKeyPrefix)
        return withContext(Dispatchers.Main.immediate) {
            if (sequence.get() != ticket) return@withContext null
            if (path == null) fallback(text, ticket) else play(path, text, ticket)
            path
        }
    }

    data class CachedAudio(val wordPath: String?, val explanationPath: String?)

    suspend fun preCacheWordAndExplanation(
        lemma: String, explanation: String?, voice: String, rate: String = "+0%"
    ) = CachedAudio(
        preCache(lemma, voice, rate, "word_$lemma"),
        explanation?.let { preCache(it, voice, rate, "exp_$lemma") }
    )

    suspend fun preCache(
        text: String, voice: String, rate: String = "+0%", cacheKeyPrefix: String = "tts"
    ): String? = withContext(Dispatchers.IO) {
        val clean = text.trim()
        if (clean.isEmpty()) return@withContext null
        val file = resolveCacheFile(cacheKeyPrefix, voice, rate, clean)
        val generation = cacheGeneration.get()
        fileLocks[file.hashCode() and 31].withLock {
            if (file.length() > 256) return@withLock file.path
            try {
                val data = withTimeout(25_000L) {
                    try {
                        requestEdgeTtsBytes(clean, voice, rate)
                    } catch (e: ClockSkewException) {
                        clockSkewSeconds = e.newSkewSeconds
                        requestEdgeTtsBytes(clean, voice, rate)
                    }
                }
                check(data.size > 256)
                cacheLock.withLock {
                    check(generation == cacheGeneration.get())
                    val tmp = File.createTempFile("tts", ".tmp", cacheDir)
                    try {
                        tmp.writeBytes(data)
                        check(tmp.renameTo(file))
                    } finally {
                        tmp.delete()
                    }
                }
                file.path
            } catch (e: CancellationException) {
                currentCoroutineContext().ensureActive()
                null // Only the local WebSocket deadline expired.
            } catch (_: Exception) {
                null
            }
        }
    }

    // Synthesizing to a file keeps pause, audio focus and track changes inside Media3.
    private val fallbackLock = Mutex()
    private val engineReady = kotlinx.coroutines.CompletableDeferred<Boolean>()
    private val fileEngine by lazy {
        TextToSpeech(context.applicationContext) { engineReady.complete(it == TextToSpeech.SUCCESS) }
    }

    suspend fun queueAudio(text: String, voice: String, rate: String, prefix: String): String? {
        val local = withContext(Dispatchers.IO) {
            val mp3 = resolveCacheFile(prefix, voice, rate, text.trim())
            val wav = File(cacheDir, "local_" + sha256Hex(text) + ".wav")
            listOf(mp3, wav).firstOrNull { it.length() > 256 }?.path
        }
        if (local != null) return local
        kotlinx.coroutines.withTimeoutOrNull(6000L) { preCache(text, voice, rate, prefix) }?.let { return it }
        return withContext(Dispatchers.IO) {
            fallbackLock.withLock {
                val engine = fileEngine
                val target = File(cacheDir, "local_" + sha256Hex(text) + ".wav")
                if (target.length() > 256) return@withLock target.path
                if (kotlinx.coroutines.withTimeoutOrNull(5000L) { engineReady.await() } != true) return@withLock null
                val tmp = File.createTempFile("speech", ".wav", cacheDir)
                val id = UUID.randomUUID().toString()
                val done = kotlinx.coroutines.CompletableDeferred<Boolean>()
                try {
                    engine.language = Locale.US
                    engine.setOnUtteranceProgressListener(object : android.speech.tts.UtteranceProgressListener() {
                        override fun onStart(utteranceId: String?) = Unit
                        override fun onDone(utteranceId: String?) { if (id == utteranceId) done.complete(true) }
                        override fun onError(utteranceId: String?) { if (id == utteranceId) done.complete(false) }
                    })
                    if (engine.synthesizeToFile(text, android.os.Bundle(), tmp, id) != TextToSpeech.SUCCESS)
                        return@withLock null
                    if (kotlinx.coroutines.withTimeoutOrNull(12000L) { done.await() } == true &&
                        tmp.length() > 256 && tmp.renameTo(target)) target.path else null
                } finally {
                    engine.stop()
                    tmp.delete()
                }
            }
        }
    }

    private fun resolveCacheFile(prefix: String, voice: String, rate: String, text: String): File {
        val hash = sha256Hex("$voice|$rate|$text").take(20)
        val safe = prefix.replace(Regex("[^a-zA-Z0-9_'-]"), "_").take(80)
        return File(cacheDir, "${safe}_$hash.mp3")
    }

    private class ClockSkewException(val newSkewSeconds: Long) : Exception("Clock skew adjusted")

    private suspend fun requestEdgeTtsBytes(
        text: String,
        voice: String,
        rate: String
    ): ByteArray = suspendCancellableCoroutine { cont ->
        val completed = AtomicBoolean(false)
        fun fail(e: Throwable) {
            if (completed.compareAndSet(false, true)) cont.resumeWithException(e)
        }
        val connId = UUID.randomUUID().toString().replace("-", "")
        val secMsGec = generateSecMsGec()
        val url = "$BASE_WSS?TrustedClientToken=$TRUSTED_CLIENT_TOKEN" +
            "&Sec-MS-GEC=$secMsGec" +
            "&Sec-MS-GEC-Version=$SEC_MS_GEC_VERSION" +
            "&ConnectionId=$connId"

        val request = Request.Builder()
            .url(url)
            .header("Origin", "chrome-extension://jdiccldimpdaibmpdkjnbmckianbfold")
            .header("Pragma", "no-cache")
            .header("Cache-Control", "no-cache")
            .header(
                "User-Agent",
                "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Safari/537.36 Edg/130.0.0.0"
            )
            .build()

        val audioStream = ByteArrayOutputStream()
        val requestId = UUID.randomUUID().toString().replace("-", "")

        val ws = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                val timestamp = utcHeaderDate()
                val configMsg = buildString {
                    append("X-Timestamp:$timestamp\r\n")
                    append("Content-Type:application/json; charset=utf-8\r\n")
                    append("Path:speech.config\r\n\r\n")
                    append(
                        """{"context":{"synthesis":{"audio":{"metadataoptions":{"sentenceBoundaryEnabled":"false","wordBoundaryEnabled":"false"},"outputFormat":"audio-24khz-48kbitrate-mono-mp3"}}}}"""
                    )
                }
                webSocket.send(configMsg)

                val escaped = escapeXml(text)
                val ssml = "<speak version='1.0' xmlns='http://www.w3.org/2001/10/synthesis' xml:lang='en-US'>" +
                    "<voice name='$voice'><prosody pitch='+0Hz' rate='$rate' volume='+0%'>$escaped</prosody></voice></speak>"
                val ssmlMsg = buildString {
                    append("X-RequestId:$requestId\r\n")
                    append("Content-Type:application/ssml+xml\r\n")
                    append("X-Timestamp:$timestamp\r\n")
                    append("Path:ssml\r\n\r\n")
                    append(ssml)
                }
                webSocket.send(ssmlMsg)
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                if (text.contains("Path:turn.end")) {
                    webSocket.close(1000, "done")
                    if (completed.compareAndSet(false, true)) {
                        val data = audioStream.toByteArray()
                        if (data.isNotEmpty()) cont.resume(data)
                        else cont.resumeWithException(IllegalStateException("Edge-TTS 返回音频为空"))
                    }
                }
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                val raw = bytes.toByteArray()
                if (raw.size > 2) {
                    val headerLen = ((raw[0].toInt() and 0xFF) shl 8) or (raw[1].toInt() and 0xFF)
                    val audioStart = headerLen + 2
                    if (audioStart in 2 until raw.size) {
                        audioStream.write(raw, audioStart, raw.size - audioStart)
                    }
                }
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
                fail(IllegalStateException("语音连接提前关闭 ($code)"))
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                fail(IllegalStateException("语音连接已关闭 ($code)"))
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (!cont.isActive) return
                val dateHeader = response?.header("Date")
                if (response?.code == 403 && !dateHeader.isNullOrBlank()) {
                    val skew = parseSkewFromHttpDate(dateHeader)
                    if (skew != null && skew != clockSkewSeconds) {
                        fail(ClockSkewException(skew))
                        return
                    }
                }
                fail(t)
            }
        })

        cont.invokeOnCancellation { completed.set(true); ws.cancel() }
    }

    private fun generateSecMsGec(): String {
        val unixSec = System.currentTimeMillis() / 1000L + clockSkewSeconds
        val winSec = unixSec + WIN_EPOCH_SECONDS
        val roundedSec = (winSec / 300L) * 300L
        val ticks = roundedSec * 10_000_000L
        return sha256Hex("$ticks$TRUSTED_CLIENT_TOKEN").uppercase(Locale.US)
    }

    private fun parseSkewFromHttpDate(dateStr: String): Long? {
        return runCatching {
            val fmt = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss z", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("GMT")
            }
            val serverDate = fmt.parse(dateStr) ?: return null
            (serverDate.time - System.currentTimeMillis()) / 1000L
        }.getOrNull()
    }

    private fun utcHeaderDate(): String {
        val fmt = SimpleDateFormat("EEE MMM dd yyyy HH:mm:ss 'GMT+0000 (Coordinated Universal Time)'", Locale.US)
        fmt.timeZone = TimeZone.getTimeZone("UTC")
        return fmt.format(Date())
    }

    private fun sha256Hex(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    private fun escapeXml(input: String): String = input
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&apos;")

    private fun play(path: String, text: String, ticket: Long) {
        val player = MediaPlayer()
        mediaPlayer = player
        fun finish() {
            if (mediaPlayer === player) {
                mediaPlayer = null
                player.release()
            }
        }
        try {
            player.setOnPreparedListener {
                if (sequence.get() == ticket && mediaPlayer === it) it.start() else finish()
            }
            player.setOnCompletionListener { finish() }
            player.setOnErrorListener { _, _, _ ->
                finish()
                fallback(text, ticket)
                true
            }
            player.setDataSource(path)
            player.prepareAsync()
        } catch (_: Exception) {
            finish()
            fallback(text, ticket)
        }
    }

    private fun fallback(text: String, ticket: Long) {
        if (androidTtsReady && sequence.get() == ticket) {
            androidTts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "osmecho_fallback")
        }
    }
}