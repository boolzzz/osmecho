package com.boolzzz.osmecho.domain

import com.boolzzz.osmecho.network.TranscriptSegment
import java.io.File

object SubtitleParser {

    private val timeRangeRegex = Regex(
        """(\d{1,2}:)?(\d{2}):(\d{2})[.,](\d{3})\s*-->\s*(\d{1,2}:)?(\d{2}):(\d{2})[.,](\d{3})"""
    )
    private val htmlOrCueTagRegex = Regex("""<[^>]+>""")
    private val multiSpaceRegex = Regex("""\s+""")

    fun parseFile(file: File): List<TranscriptSegment> {
        return parseBytes(file.readBytes())
    }

    fun parseBytes(bytes: ByteArray): List<TranscriptSegment> {
        val charset = when {
            bytes.size >= 2 && bytes[0] == 0xff.toByte() && bytes[1] == 0xfe.toByte() -> Charsets.UTF_16LE
            bytes.size >= 2 && bytes[0] == 0xfe.toByte() && bytes[1] == 0xff.toByte() -> Charsets.UTF_16BE
            else -> Charsets.UTF_8
        }
        return parseText(String(bytes, charset))
    }

    fun parseText(raw: String): List<TranscriptSegment> {
        val normalized = raw.replace("\r\n", "\n").replace("\r", "\n").removePrefix("\uFEFF")
        val blocks = normalized.split(Regex("\n\\s*\n"))
        val rawSegments = mutableListOf<TranscriptSegment>()

        for (block in blocks) {
            val lines = block.lines().map { it.trim() }.filter { it.isNotEmpty() }
            if (lines.isEmpty()) continue
            val timeLineIndex = lines.indexOfFirst { timeRangeRegex.containsMatchIn(it) }
            if (timeLineIndex == -1) continue

            val match = timeRangeRegex.find(lines[timeLineIndex]) ?: continue
            val startMs = parseTimestampMs(
                hours = match.groupValues[1].removeSuffix(":").toLongOrNull() ?: 0L,
                minutes = match.groupValues[2].toLongOrNull() ?: 0L,
                seconds = match.groupValues[3].toLongOrNull() ?: 0L,
                millis = match.groupValues[4].toLongOrNull() ?: 0L
            )
            val endMs = parseTimestampMs(
                hours = match.groupValues[5].removeSuffix(":").toLongOrNull() ?: 0L,
                minutes = match.groupValues[6].toLongOrNull() ?: 0L,
                seconds = match.groupValues[7].toLongOrNull() ?: 0L,
                millis = match.groupValues[8].toLongOrNull() ?: 0L
            )

            val contentLines = lines.drop(timeLineIndex + 1)
                .map { cleanCueText(it) }
                .filter { it.isNotBlank() }

            if (contentLines.isEmpty()) continue
            val text = contentLines.joinToString(" ")
            rawSegments.add(
                TranscriptSegment(
                    startMs = startMs,
                    endMs = endMs.coerceAtLeast(startMs + 400L),
                    textEn = text
                )
            )
        }

        return deduplicateAutoCaptions(rawSegments)
    }

    /**
     * YouTube auto-generated VTT often repeats the previous line on the next scrolling cue.
     * This merges/deduplicates overlapping cues cleanly so learners see crisp sentences.
     */
    private fun deduplicateAutoCaptions(segments: List<TranscriptSegment>): List<TranscriptSegment> {
        if (segments.size <= 1) return segments
        val cleaned = mutableListOf<TranscriptSegment>()
        for (seg in segments) {
            val prev = cleaned.lastOrNull()
            if (prev == null || seg.startMs < prev.startMs || seg.startMs > prev.endMs + 150L) {
                cleaned.add(seg)
                continue
            }
            val prevLower = prev.textEn.lowercase()
            val currLower = seg.textEn.lowercase()

            when {
                // Exact duplicate
                prevLower == currLower && seg.startMs < prev.endMs -> {
                    cleaned[cleaned.lastIndex] = prev.copy(endMs = maxOf(prev.endMs, seg.endMs))
                }
                prevLower == currLower -> cleaned.add(seg)
                // Current cue strictly extends previous rolling cue
                currLower.startsWith("$prevLower ") && (seg.startMs - prev.startMs) < 4000L -> {
                    cleaned[cleaned.lastIndex] = prev.copy(
                        endMs = maxOf(prev.endMs, seg.endMs),
                        textEn = seg.textEn
                    )
                }
                // Current cue starts with the tail of previous cue (scrolling 2-line caption)
                else -> {
                    val trimmed = stripLeadingOverlap(prev.textEn, seg.textEn)
                    if (trimmed.isNotBlank()) {
                        cleaned.add(seg.copy(textEn = trimmed))
                    }
                }
            }
        }
        return cleaned
    }

    private fun stripLeadingOverlap(prev: String, curr: String): String {
        val prevWords = prev.split(" ")
        val currWords = curr.split(" ")
        val maxOverlap = minOf(prevWords.size, currWords.size)
        for (len in maxOverlap downTo 3) {
            val prevTail = prevWords.takeLast(len).joinToString(" ").lowercase()
            val currHead = currWords.take(len).joinToString(" ").lowercase()
            if (prevTail == currHead) {
                return currWords.drop(len).joinToString(" ").trim()
            }
        }
        return curr
    }

    private fun parseTimestampMs(hours: Long, minutes: Long, seconds: Long, millis: Long): Long {
        return hours * 3_600_000L + minutes * 60_000L + seconds * 1_000L + millis
    }

    private fun cleanCueText(raw: String): String {
        return raw
            .replace(htmlOrCueTagRegex, "")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&nbsp;", " ")
            .replace("&#39;", "'")
            .replace("&quot;", "\"")
            .replace(multiSpaceRegex, " ")
            .trim()
    }
}
