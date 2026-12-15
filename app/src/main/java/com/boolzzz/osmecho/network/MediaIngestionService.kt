package com.boolzzz.osmecho.network

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import com.boolzzz.osmecho.domain.SubtitleParser
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

data class DownloadedMediaBundle(
    val title: String,
    val sourceUrl: String,
    val sourcePlatform: String,
    val mediaFile: File,
    val isVideo: Boolean,
    val thumbnailFile: File?,
    val durationMs: Long,
    val subtitles: List<TranscriptSegment>,
    val audioForAsrFile: File? // Compact audio file for ASR when subtitles are missing
)

class MediaIngestionService(private val context: Context) {

    private val urlExtractRegex = Regex("""https?://[^\s\u3000"'<>]+""")

    private val mediaRootDir: File by lazy {
        File(context.filesDir, "media").apply { mkdirs() }
    }

    fun extractFirstUrl(sharedText: String): String? {
        return urlExtractRegex.find(sharedText)?.value?.trimEnd('.', ',', ')', ']', '】')
    }

    fun detectPlatform(url: String): String {
        val lower = url.lowercase()
        return when {
            lower.contains("youtube.com") || lower.contains("youtu.be") -> "YouTube"
            lower.contains("bilibili.com") || lower.contains("b23.tv") -> "Bilibili"
            lower.contains("x.com") || lower.contains("twitter.com") || lower.contains("t.co") -> "X"
            else -> "Web"
        }
    }

    suspend fun updateYtDlp(): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val status = YoutubeDL.getInstance()
                .updateYoutubeDL(context, YoutubeDL.UpdateChannel.STABLE)
            when (status) {
                YoutubeDL.UpdateStatus.DONE -> "yt-dlp 已更新到最新版本！"
                YoutubeDL.UpdateStatus.ALREADY_UP_TO_DATE -> "yt-dlp 已经是最新版本。"
                else -> "更新完成。"
            }
        }
    }

    suspend fun downloadFromUrl(
        rawInput: String,
        saveAsVideo: Boolean,
        onProgress: (String) -> Unit
    ): Result<DownloadedMediaBundle> = withContext(Dispatchers.IO) {
        runCatching {
            val url = extractFirstUrl(rawInput)
                ?: throw IllegalArgumentException("未在输入内容中检测到有效链接")
            val platform = detectPlatform(url)
            val bundleDir = File(mediaRootDir, UUID.randomUUID().toString()).apply { mkdirs() }

            onProgress("正在获取视频信息 ($platform)...")
            val info = runCatching { YoutubeDL.getInstance().getInfo(url) }.getOrNull()
            val title = info?.title?.takeIf { it.isNotBlank() } ?: "$platform 视频"

            onProgress(if (saveAsVideo) "正在下载轻量视频与英文字幕..." else "正在提取音频与英文字幕...")
            val outputTemplate = File(bundleDir, "media.%(ext)s").absolutePath
            val req = YoutubeDLRequest(url).apply {
                addOption("-o", outputTemplate)
                addOption("--no-playlist")
                addOption("--no-mtime")
                addOption("--write-thumbnail")
                addOption("--write-subs")
                addOption("--write-auto-subs")
                addOption("--sub-langs", "en.*,en,en-US,en-GB")
                addOption("--sub-format", "vtt/srt/best")
                addOption("--convert-subs", "vtt")
                if (saveAsVideo) {
                    // Lightweight video <= 720p MP4 for smooth offline learning
                    addOption("-f", "bestvideo[height<=720][ext=mp4]+bestaudio[ext=m4a]/best[height<=720][ext=mp4]/best[height<=720]/best")
                    addOption("--merge-output-format", "mp4")
                } else {
                    addOption("-x")
                    addOption("--audio-format", "m4a")
                    addOption("--audio-quality", "5")
                }
            }

            YoutubeDL.getInstance().execute(req, bundleDir.name) { progress, _, _ ->
                if (progress >= 0f) {
                    onProgress(
                        if (saveAsVideo) "下载视频中... ${progress.toInt()}%"
                        else "下载音频中... ${progress.toInt()}%"
                    )
                }
            }

            val files = bundleDir.listFiles().orEmpty()
            val mediaFile = files.firstOrNull {
                it.name.startsWith("media.") && it.extension.lowercase() in setOf(
                    "mp4", "mkv", "webm", "m4a", "mp3", "opus", "ogg"
                )
            } ?: throw IllegalStateException("未能找到下载后的媒体文件，请检查网络或更新 yt-dlp")

            val thumbFile = files.firstOrNull {
                it.extension.lowercase() in setOf("jpg", "jpeg", "png", "webp")
            }

            val subFile = files
                .filter { it.extension.lowercase() in setOf("vtt", "srt") }
                .sortedBy { if (it.name.contains(".en.", ignoreCase = true)) 0 else 1 }
                .firstOrNull()

            val parsedSubtitles = subFile?.let { SubtitleParser.parseFile(it) }.orEmpty()

            // If subtitles are missing and we saved video, grab a small audio file for fast AI transcription
            var audioForAsr: File? = if (parsedSubtitles.isEmpty()) {
                if (!saveAsVideo) mediaFile else extractCompactAudioForAsr(url, bundleDir, onProgress)
            } else null

            if (parsedSubtitles.isEmpty() && audioForAsr == null) {
                audioForAsr = mediaFile
            }

            val durationMs = extractDurationMs(mediaFile)
                .takeIf { it > 0L } ?: ((info?.duration ?: 0) * 1000L)

            DownloadedMediaBundle(
                title = title,
                sourceUrl = url,
                sourcePlatform = platform,
                mediaFile = mediaFile,
                isVideo = saveAsVideo && mediaFile.extension.lowercase() in setOf("mp4", "mkv", "webm"),
                thumbnailFile = thumbFile,
                durationMs = durationMs,
                subtitles = parsedSubtitles,
                audioForAsrFile = audioForAsr
            )
        }
    }

    private fun extractCompactAudioForAsr(
        url: String,
        bundleDir: File,
        onProgress: (String) -> Unit
    ): File? {
        return runCatching {
            onProgress("未找到原字幕，正在准备轻量音频用于 AI 转写...")
            val asrTemplate = File(bundleDir, "asr_audio.%(ext)s").absolutePath
            val req = YoutubeDLRequest(url).apply {
                addOption("-o", asrTemplate)
                addOption("--no-playlist")
                addOption("-x")
                addOption("--audio-format", "mp3")
                addOption("--audio-quality", "7") // compact low bitrate for fast ASR upload
            }
            YoutubeDL.getInstance().execute(req, "${bundleDir.name}_asr", null)
            bundleDir.listFiles()?.firstOrNull { it.name.startsWith("asr_audio.") }
        }.getOrNull()
    }

    suspend fun importLocalMedia(
        mediaUri: Uri,
        subtitleUri: Uri?,
        onProgress: (String) -> Unit
    ): Result<DownloadedMediaBundle> = withContext(Dispatchers.IO) {
        runCatching {
            val bundleDir = File(mediaRootDir, UUID.randomUUID().toString()).apply { mkdirs() }
            val fileName = queryDisplayName(mediaUri) ?: "local_media.mp4"
            val ext = fileName.substringAfterLast('.', "mp4").lowercase()
            val title = fileName.substringBeforeLast('.')

            onProgress("正在复制本地媒体文件...")
            val destMedia = File(bundleDir, "media.$ext")
            context.contentResolver.openInputStream(mediaUri)?.use { input ->
                destMedia.outputStream().use { output -> input.copyTo(output) }
            } ?: throw IllegalStateException("无法读取所选媒体文件")

            val subtitles = if (subtitleUri != null) {
                onProgress("正在解析本地字幕...")
                val rawSub = context.contentResolver.openInputStream(subtitleUri)
                    ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                SubtitleParser.parseText(rawSub)
            } else {
                emptyList()
            }

            val isVideo = ext in setOf("mp4", "mkv", "webm", "mov", "avi")
            val durationMs = extractDurationMs(destMedia)

            DownloadedMediaBundle(
                title = title,
                sourceUrl = "",
                sourcePlatform = "Local",
                mediaFile = destMedia,
                isVideo = isVideo,
                thumbnailFile = null,
                durationMs = durationMs,
                subtitles = subtitles,
                audioForAsrFile = if (subtitles.isEmpty()) destMedia else null
            )
        }
    }

    fun deleteMediaBundle(mediaPath: String) {
        runCatching {
            val file = File(mediaPath)
            val parent = file.parentFile
            if (parent != null && parent.parentFile?.name == "media") {
                parent.deleteRecursively()
            } else {
                file.delete()
            }
        }
    }

    private fun extractDurationMs(file: File): Long {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        } catch (_: Exception) {
            0L
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun queryDisplayName(uri: Uri): String? {
        return context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && cursor.moveToFirst()) cursor.getString(idx) else null
        }
    }
}
