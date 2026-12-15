package com.boolzzz.osmecho.network

import android.content.Context
import android.media.MediaPlayer
import android.speech.tts.TextToSpeech
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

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

    fun getCacheSizeBytes(): Long {
        return cacheDir.listFiles()?.sumOf { it.length() } ?: 0L
    }

    fun clearCache() {
        cacheDir.listFiles()?.forEach { it.delete() }
    }

    fun stopSpeaking() {
        runCatching {
            mediaPlayer?.stop()
            mediaPlayer?.release()
        }
        mediaPlayer = null
        runCatching { androidTts?.stop() }
    }

    /**
     * Synthesizes (or retrieves from offline local cache) natural Edge-TTS MP3 and plays it.
     * Falls back seamlessly to Android native TTS when offline or if Edge-TTS is temporarily unavailable.
     */
    suspend fun speak(
        text: String,
        voice: String,
        rate: String = "+0%",
        cacheKeyPrefix: String = "tts"
    ): String? {
        val cleanText = text.trim()
        if (cleanText.isBlank()) return null

        val cachedFile = resolveCacheFile(cacheKeyPrefix, voice, rate, cleanText)
        if (cachedFile.exists() && cachedFile.length() > 256) {
            playMp3File(cachedFile)
            return cachedFile.absolutePath
        }

        val synthResult = runCatching {
            synthesizeToFile(cleanText, voice, rate, cachedFile)
        }

        return if (synthResult.isSuccess && cachedFile.exists() && cachedFile.length() > 256) {
            playMp3File(cachedFile)
            cachedFile.absolutePath
        } else {
            // Offline or blocked fallback -> local Android TTS
            speakWithAndroidTts(cleanText)
            null
        }
    }

    suspend fun preCache(
        text: String,
        voice: String,
        rate: String = "+0%",
        cacheKeyPrefix: String = "tts"
    ): String? {
        val cleanText = text.trim()
        if (cleanText.isBlank()) return null
        val cachedFile = resolveCacheFile(cacheKeyPrefix, voice, rate, cleanText)
        if (cachedFile.exists() && cachedFile.length() > 256) return cachedFile.absolutePath
        return runCatching {
            synthesizeToFile(cleanText, voice, rate, cachedFile)
            cachedFile.absolutePath
        }.getOrNull()
    }

    private fun resolveCacheFile(prefix: String, voice: String, rate: String, text: String): File {
        val hash = sha256Hex("$voice|$rate|$text").take(20)
        return File(cacheDir, "${prefix}_$hash.mp3")
    }

    private suspend fun synthesizeToFile(
        text: String,
        voice: String,
        rate: String,
        outFile: File
    ) = withContext(Dispatchers.IO) {
        try {
            val bytes = requestEdgeTtsBytes(text, voice, rate)
            outFile.writeBytes(bytes)
        } catch (e: ClockSkewException) {
            clockSkewSeconds = e.newSkewSeconds
            val bytes = requestEdgeTtsBytes(text, voice, rate)
            outFile.writeBytes(bytes)
        }
    }

    private class ClockSkewException(val newSkewSeconds: Long) : Exception("Clock skew adjusted")

    private suspend fun requestEdgeTtsBytes(
        text: String,
        voice: String,
        rate: String
    ): ByteArray = suspendCancellableCoroutine { cont ->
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
                    if (cont.isActive) {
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

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (!cont.isActive) return
                val dateHeader = response?.header("Date")
                if (response?.code == 403 && !dateHeader.isNullOrBlank()) {
                    val skew = parseSkewFromHttpDate(dateHeader)
                    if (skew != null && skew != clockSkewSeconds) {
                        cont.resumeWithException(ClockSkewException(skew))
                        return
                    }
                }
                cont.resumeWithException(t)
            }
        })

        cont.invokeOnCancellation { ws.cancel() }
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

    private suspend fun playMp3File(file: File) = withContext(Dispatchers.Main) {
        stopSpeaking()
        mediaPlayer = MediaPlayer().apply {
            setDataSource(file.absolutePath)
            setOnCompletionListener {
                it.release()
                if (mediaPlayer === it) mediaPlayer = null
            }
            prepare()
            start()
        }
    }

    private suspend fun speakWithAndroidTts(text: String) = withContext(Dispatchers.Main) {
        stopSpeaking()
        if (androidTtsReady) {
            androidTts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "osmecho_fallback")
        }
    }
}
