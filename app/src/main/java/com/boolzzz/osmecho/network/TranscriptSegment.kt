package com.boolzzz.osmecho.network

data class TranscriptSegment(
    val startMs: Long,
    val endMs: Long,
    val textEn: String,
    val textZh: String = ""
)
