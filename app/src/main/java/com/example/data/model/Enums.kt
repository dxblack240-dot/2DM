package com.example.data.model

import kotlinx.serialization.Serializable

enum class DownloadStatus {
    QUEUED,
    RUNNING,
    PAUSED,
    COMPLETED,
    FAILED,
    SCHEDULED
}

enum class MediaCategory {
    ALL,
    VIDEO,
    AUDIO,
    DOCUMENT,
    IMAGE,
    ARCHIVE,
    OTHER
}

enum class ThemeMode {
    SYSTEM,
    DARK,
    LIGHT
}

enum class AudioConvertFormat(val extension: String, val label: String) {
    MP3_192("mp3", "MP3 (192 kbps)"),
    MP3_320("mp3", "MP3 (320 kbps)"),
    M4A_AAC("m4a", "M4A (AAC)")
}

enum class SortOrder {
    DATE_DESC,
    NAME_ASC,
    SIZE_DESC
}

@Serializable
data class MediaVariant(
    val label: String,
    val url: String,
    val fileName: String,
    val mimeType: String,
    val sizeBytes: Long = -1L,
    val qualityTag: String = ""
)

data class LinkInspectResult(
    val sourceUrl: String,
    val title: String,
    val sourceProvider: String,
    val variants: List<MediaVariant>,
    val supportsRange: Boolean = false,
    val noticeMessage: String? = null
)

data class DetectedWebMedia(
    val url: String,
    val title: String,
    val mimeType: String,
    val sizeHint: String = ""
)
