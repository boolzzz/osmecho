package com.boolzzz.osmecho.network

import android.content.Context
import android.content.Intent
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import com.boolzzz.osmecho.domain.SubtitleParser
import com.boolzzz.osmecho.network.ai.resultOf
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class DownloadedMediaBundle(
    val title: String,
    val mediaFile: File,
    val isVideo: Boolean,
    val thumbnailFile: File?,
    val durationMs: Long
)

class MediaIngestionService(
    private val context: Context,
    private val awaitReady: suspend () -> Boolean
) {
    fun retainReadPermission(uri: Uri) {
        // Providers without persistable grants can still serve this session.
        runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
    }

    fun releaseReadPermission(uri: Uri) {
        runCatching { context.contentResolver.releasePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
    }

    private fun directory(id: Long) = File(mediaRootDir, "import-$id").apply { mkdirs() }

    suspend fun subtitles(mediaPath: String, source: String?): List<TranscriptSegment> = withContext(Dispatchers.IO) {
        if (!source.isNullOrEmpty()) {
            val bytes = context.contentResolver.openInputStream(Uri.parse(source))?.use { it.readBytes() }
                ?: error("无法读取所选字幕，请重新选择")
            return@withContext SubtitleParser.parseBytes(bytes).also { check(it.isNotEmpty()) { "无法解析所选字幕" } }
        }
        File(mediaPath).parentFile?.listFiles().orEmpty()
            .filter { it.extension.lowercase() in setOf("vtt", "srt") }
            .sortedByDescending { it.name.contains(".en.", ignoreCase = true) }
            .firstNotNullOfOrNull { SubtitleParser.parseFile(it).takeIf { lines -> lines.isNotEmpty() } }
            .orEmpty()
    }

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
        resultOf {
            check(awaitReady()) { "媒体工具初始化失败" }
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
        id: Long,
        rawInput: String,
        saveAsVideo: Boolean,
        onProgress: (String) -> Unit
    ): Result<DownloadedMediaBundle> = withContext(Dispatchers.IO) {
        resultOf {
            check(awaitReady()) { "媒体工具初始化失败" }
            val url = extractFirstUrl(rawInput)
                ?: throw IllegalArgumentException("未在输入内容中检测到有效链接")
            val platform = detectPlatform(url)
            val bundleDir = directory(id)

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
                    addOption("-f", "bestvideo[height<=720][ext=mp4]+bestaudio[ext=m4a]/best[height<=720][ext=mp4]/best[height<=720]")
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
                it.nameWithoutExtension == "media" && it.length() > 0 && it.extension.lowercase() in setOf(
                    "mp4", "mkv", "webm", "m4a", "mp3", "opus", "ogg"
                )
            } ?: throw IllegalStateException("未能找到下载后的媒体文件，请检查网络或更新 yt-dlp")

            val thumbFile = files.firstOrNull {
                it.extension.lowercase() in setOf("jpg", "jpeg", "png", "webp")
            }

            val durationMs = extractDurationMs(mediaFile)
                .takeIf { it > 0L } ?: ((info?.duration ?: 0) * 1000L)

            DownloadedMediaBundle(
                title = title,
                mediaFile = mediaFile,
                isVideo = saveAsVideo && mediaFile.extension.lowercase() in setOf("mp4", "mkv", "webm"),
                thumbnailFile = thumbFile,
                durationMs = durationMs
            )
        }
    }

    suspend fun importLocalMedia(
        id: Long,
        mediaUri: Uri,
        onProgress: (String) -> Unit
    ): Result<DownloadedMediaBundle> = withContext(Dispatchers.IO) {
        resultOf {
            val bundleDir = directory(id)
            val fileName = queryDisplayName(mediaUri) ?: "local_media.mp4"
            val ext = fileName.substringAfterLast('.', "mp4").lowercase()
                .takeIf { it.matches(Regex("[a-z0-9]{1,10}")) } ?: "mp4"
            val title = fileName.substringBeforeLast('.')

            onProgress("正在复制本地媒体文件...")
            val destMedia = File(bundleDir, "media.$ext")
            context.contentResolver.openInputStream(mediaUri)?.use { input ->
                destMedia.outputStream().use { output -> input.copyTo(output) }
            } ?: throw IllegalStateException("无法读取所选媒体文件")

            check(destMedia.length() > 0) { "媒体文件为空" }
            val isVideo = ext in setOf("mp4", "mkv", "webm", "mov", "avi")
            val durationMs = extractDurationMs(destMedia)

            DownloadedMediaBundle(
                title = title,
                mediaFile = destMedia,
                isVideo = isVideo,
                thumbnailFile = null,
                durationMs = durationMs
            )
        }
    }

    fun deleteMediaBundle(id: Long, mediaPath: String) {
        val parent = if (mediaPath.isBlank()) File(mediaRootDir, "import-$id")
            else File(mediaPath).canonicalFile.parentFile
        if (parent != null && parent.parentFile == mediaRootDir.canonicalFile) parent.deleteRecursively()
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
