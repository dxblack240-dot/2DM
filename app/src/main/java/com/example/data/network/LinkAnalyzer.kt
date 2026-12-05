package com.example.data.network

import android.net.Uri
import android.webkit.MimeTypeMap
import com.example.data.model.LinkInspectResult
import com.example.data.model.MediaCategory
import com.example.data.model.MediaVariant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONObject
import java.net.URLDecoder
import java.net.URLEncoder

class LinkAnalyzer {

    suspend fun inspectUrl(rawUrl: String): Result<LinkInspectResult> = withContext(Dispatchers.IO) {
        runCatching {
            val normalized = normalizeUrl(rawUrl)
            val uri = Uri.parse(normalized)
            val host = (uri.host ?: "").lowercase()

            when {
                host.contains("archive.org") && normalized.contains("/details/") -> {
                    inspectInternetArchive(normalized, uri)
                }
                host.contains("commons.wikimedia.org") && normalized.contains("File:") -> {
                    inspectWikimediaCommons(normalized, uri)
                }
                host.contains("youtube.com") || host.contains("youtu.be") -> {
                    inspectYouTubeMetadata(normalized)
                }
                else -> {
                    inspectDirectOrHtml(normalized)
                }
            }
        }
    }

    private fun normalizeUrl(raw: String): String {
        val trimmed = raw.trim()
        return if (trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true)
        ) {
            trimmed
        } else {
            "https://$trimmed"
        }
    }

    private fun inspectInternetArchive(url: String, uri: Uri): LinkInspectResult {
        val segments = uri.pathSegments
        val detailsIdx = segments.indexOf("details")
        val identifier = segments.getOrNull(detailsIdx + 1)
            ?: return inspectDirectOrHtml(url)

        val metaUrl = "https://archive.org/metadata/$identifier"
        val req = Request.Builder()
            .url(metaUrl)
            .header("User-Agent", OkHttpProvider.USER_AGENT)
            .build()

        OkHttpProvider.client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return inspectDirectOrHtml(url)
            val body = resp.body?.string() ?: return inspectDirectOrHtml(url)
            val json = JSONObject(body)
            val metadata = json.optJSONObject("metadata")
            val title = metadata?.optString("title").takeUnless { it.isNullOrBlank() } ?: identifier
            val files = json.optJSONArray("files") ?: return inspectDirectOrHtml(url)

            val variants = mutableListOf<MediaVariant>()
            for (i in 0 until files.length()) {
                val f = files.optJSONObject(i) ?: continue
                val name = f.optString("name")
                val format = f.optString("format")
                val size = f.optString("size").toLongOrNull() ?: -1L
                val height = f.optString("height")
                val lower = name.lowercase()
                val isUsefulMedia = lower.endsWith(".mp4") || lower.endsWith(".mkv") ||
                    lower.endsWith(".webm") || lower.endsWith(".mp3") ||
                    lower.endsWith(".m4a") || lower.endsWith(".ogg") ||
                    lower.endsWith(".flac") || lower.endsWith(".pdf") ||
                    lower.endsWith(".epub") || lower.endsWith(".zip")
                if (!isUsefulMedia) continue

                val encodedPath = name.split("/").joinToString("/") {
                    URLEncoder.encode(it, "UTF-8").replace("+", "%20")
                }
                val downloadUrl = "https://archive.org/download/$identifier/$encodedPath"
                val ext = lower.substringAfterLast('.', "")
                val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
                    ?: guessMimeFromExtension(ext)
                val quality = buildString {
                    if (format.isNotBlank()) append(format)
                    if (height.isNotBlank()) {
                        if (isNotEmpty()) append(" • ")
                        append("${height}p")
                    }
                }.ifBlank { ext.uppercase() }

                variants.add(
                    MediaVariant(
                        label = "$quality (${name.substringAfterLast('/')})",
                        url = downloadUrl,
                        fileName = name.substringAfterLast('/'),
                        mimeType = mime,
                        sizeBytes = size,
                        qualityTag = quality
                    )
                )
            }

            if (variants.isEmpty()) return inspectDirectOrHtml(url)

            return LinkInspectResult(
                sourceUrl = url,
                title = title,
                sourceProvider = "Internet Archive",
                variants = variants.sortedByDescending { it.sizeBytes },
                supportsRange = true
            )
        }
    }

    private fun inspectWikimediaCommons(url: String, uri: Uri): LinkInspectResult {
        val rawPath = uri.path ?: ""
        val fileTitle = rawPath.substringAfter("/wiki/").let {
            URLDecoder.decode(it, "UTF-8")
        }
        val apiUrl = "https://commons.wikimedia.org/w/api.php?action=query" +
            "&titles=${URLEncoder.encode(fileTitle, "UTF-8")}" +
            "&prop=imageinfo|videoinfo&iiprop=url|size|mime&viprop=url|size|mime|derivatives&format=json"

        val req = Request.Builder()
            .url(apiUrl)
            .header("User-Agent", OkHttpProvider.USER_AGENT)
            .build()

        OkHttpProvider.client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return inspectDirectOrHtml(url)
            val body = resp.body?.string() ?: return inspectDirectOrHtml(url)
            val root = JSONObject(body)
            val pages = root.optJSONObject("query")?.optJSONObject("pages")
                ?: return inspectDirectOrHtml(url)
            val firstKey = pages.keys().asSequence().firstOrNull() ?: return inspectDirectOrHtml(url)
            val page = pages.optJSONObject(firstKey) ?: return inspectDirectOrHtml(url)
            val title = page.optString("title", fileTitle).removePrefix("File:")

            val infoArray = page.optJSONArray("videoinfo") ?: page.optJSONArray("imageinfo")
                ?: return inspectDirectOrHtml(url)
            val info = infoArray.optJSONObject(0) ?: return inspectDirectOrHtml(url)

            val variants = mutableListOf<MediaVariant>()
            val origUrl = info.optString("url")
            val origMime = info.optString("mime", "application/octet-stream")
            val origSize = info.optLong("size", -1L)
            if (origUrl.isNotBlank()) {
                variants.add(
                    MediaVariant(
                        label = "Original (${origUrl.substringAfterLast('.').uppercase()})",
                        url = origUrl,
                        fileName = origUrl.substringAfterLast('/').substringBefore('?'),
                        mimeType = origMime,
                        sizeBytes = origSize,
                        qualityTag = "Original"
                    )
                )
            }

            val derivatives = info.optJSONArray("derivatives")
            if (derivatives != null) {
                for (i in 0 until derivatives.length()) {
                    val d = derivatives.optJSONObject(i) ?: continue
                    val dUrl = d.optString("src")
                    val dType = d.optString("type", "video/webm")
                    val dTitle = d.optString("shorttitle", d.optString("title", "Transcode"))
                    if (dUrl.isNotBlank()) {
                        val safeName = title.substringBeforeLast('.') + "_" +
                            dTitle.replace(Regex("[^a-zA-Z0-9_-]"), "_") + "." +
                            dUrl.substringAfterLast('.').substringBefore('?')
                        variants.add(
                            MediaVariant(
                                label = dTitle,
                                url = dUrl,
                                fileName = safeName,
                                mimeType = dType.substringBefore(';'),
                                sizeBytes = -1L,
                                qualityTag = dTitle
                            )
                        )
                    }
                }
            }

            if (variants.isEmpty()) return inspectDirectOrHtml(url)
            return LinkInspectResult(
                sourceUrl = url,
                title = title,
                sourceProvider = "Wikimedia Commons",
                variants = variants,
                supportsRange = true
            )
        }
    }

    private fun inspectYouTubeMetadata(url: String): LinkInspectResult {
        val oembedUrl = "https://www.youtube.com/oembed?url=${URLEncoder.encode(url, "UTF-8")}&format=json"
        val req = Request.Builder()
            .url(oembedUrl)
            .header("User-Agent", OkHttpProvider.USER_AGENT)
            .build()

        var title = "YouTube Media"
        var author = ""
        runCatching {
            OkHttpProvider.client.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    val json = JSONObject(resp.body?.string() ?: "{}")
                    title = json.optString("title", title)
                    author = json.optString("author_name", "")
                }
            }
        }
        val displayTitle = if (author.isNotBlank()) "$title — $author" else title
        return LinkInspectResult(
            sourceUrl = url,
            title = displayTitle,
            sourceProvider = "YouTube",
            variants = emptyList(),
            supportsRange = false,
            noticeMessage = "YOUTUBE_RESTRICTED"
        )
    }

    private fun inspectDirectOrHtml(url: String): LinkInspectResult {
        val headReq = Request.Builder()
            .url(url)
            .head()
            .header("User-Agent", OkHttpProvider.USER_AGENT)
            .build()

        var contentType = ""
        var contentLength = -1L
        var acceptRanges = false
        var dispositionName: String? = null
        var finalUrl = url

        runCatching {
            OkHttpProvider.client.newCall(headReq).execute().use { resp ->
                finalUrl = resp.request.url.toString()
                contentType = resp.header("Content-Type")?.substringBefore(';')?.trim()?.lowercase().orEmpty()
                contentLength = resp.header("Content-Length")?.toLongOrNull() ?: -1L
                acceptRanges = resp.header("Accept-Ranges")?.equals("bytes", ignoreCase = true) == true
                dispositionName = parseContentDisposition(resp.header("Content-Disposition"))
            }
        }

        if (contentType.isBlank() || contentType.contains("text/html")) {
            val getReq = Request.Builder()
                .url(finalUrl)
                .header("User-Agent", OkHttpProvider.USER_AGENT)
                .header("Range", "bytes=0-65535")
                .build()

            OkHttpProvider.client.newCall(getReq).execute().use { resp ->
                finalUrl = resp.request.url.toString()
                contentType = resp.header("Content-Type")?.substringBefore(';')?.trim()?.lowercase().orEmpty()
                val contentRangeTotal = resp.header("Content-Range")?.substringAfter('/')?.toLongOrNull()
                if (contentRangeTotal != null) {
                    contentLength = contentRangeTotal
                    acceptRanges = true
                } else if (contentLength <= 0) {
                    contentLength = resp.header("Content-Length")?.toLongOrNull() ?: -1L
                }
                if (!acceptRanges) {
                    acceptRanges = resp.code == 206 ||
                        resp.header("Accept-Ranges")?.equals("bytes", ignoreCase = true) == true
                }
                if (dispositionName == null) {
                    dispositionName = parseContentDisposition(resp.header("Content-Disposition"))
                }

                if (contentType.contains("text/html")) {
                    val html = resp.body?.string().orEmpty()
                    val htmlMedia = extractHtmlMediaVariants(finalUrl, html)
                    if (htmlMedia.variants.isNotEmpty()) {
                        return htmlMedia
                    }
                }
            }
        }

        val fileName = dispositionName ?: deriveFileName(finalUrl, contentType)
        val effectiveMime = contentType.ifBlank {
            guessMimeFromExtension(fileName.substringAfterLast('.', ""))
        }

        return LinkInspectResult(
            sourceUrl = finalUrl,
            title = fileName,
            sourceProvider = Uri.parse(finalUrl).host ?: "Direct Link",
            variants = listOf(
                MediaVariant(
                    label = effectiveMime.uppercase().substringAfter('/'),
                    url = finalUrl,
                    fileName = fileName,
                    mimeType = effectiveMime,
                    sizeBytes = contentLength,
                    qualityTag = if (acceptRanges) "Multi-Range" else "Direct"
                )
            ),
            supportsRange = acceptRanges
        )
    }

    private fun extractHtmlMediaVariants(baseUrl: String, html: String): LinkInspectResult {
        val title = Regex("<title[^>]*>(.*?)</title>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .find(html)?.groupValues?.getOrNull(1)?.trim()?.take(80) ?: "Web Media"

        val mediaRegex = Regex(
            """(?:src|href|content)=["'](https?://[^"']+\.(?:mp4|m4a|mp3|webm|mkv|ogg|pdf|zip|epub)(?:\?[^"']*)?)["']""",
            RegexOption.IGNORE_CASE
        )
        val ogVideoRegex = Regex(
            """property=["']og:(?:video|audio)(?::url)?["']\s+content=["'](https?://[^"']+)["']""",
            RegexOption.IGNORE_CASE
        )

        val discovered = linkedSetOf<String>()
        ogVideoRegex.findAll(html).forEach { discovered.add(it.groupValues[1]) }
        mediaRegex.findAll(html).forEach { discovered.add(it.groupValues[1]) }

        val variants = discovered.take(10).map { foundUrl ->
            val cleanName = deriveFileName(foundUrl, "")
            val ext = cleanName.substringAfterLast('.', "")
            val mime = guessMimeFromExtension(ext)
            MediaVariant(
                label = "${ext.uppercase()} • $cleanName",
                url = foundUrl,
                fileName = cleanName,
                mimeType = mime,
                sizeBytes = -1L,
                qualityTag = ext.uppercase()
            )
        }

        return LinkInspectResult(
            sourceUrl = baseUrl,
            title = title,
            sourceProvider = Uri.parse(baseUrl).host ?: "Web Page",
            variants = variants,
            supportsRange = true
        )
    }

    private fun parseContentDisposition(header: String?): String? {
        if (header.isNullOrBlank()) return null
        val match = Regex("""filename\*?=(?:UTF-8'')?["']?([^"';]+)["']?""", RegexOption.IGNORE_CASE)
            .find(header)
        return match?.groupValues?.getOrNull(1)?.trim()
    }

    companion object {
        fun deriveFileName(url: String, mimeType: String): String {
            val pathSegment = Uri.parse(url).lastPathSegment?.substringBefore('?')?.trim()
            if (!pathSegment.isNullOrBlank() && pathSegment.contains('.')) {
                return pathSegment.replace(Regex("[^a-zA-Z0-9._-]"), "_")
            }
            val ext = MimeTypeMap.getSingleton().getExtensionFromMimeType(mimeType)
                ?: when {
                    mimeType.contains("mp4") -> "mp4"
                    mimeType.contains("mpeg") -> "mp3"
                    mimeType.contains("pdf") -> "pdf"
                    mimeType.contains("zip") -> "zip"
                    else -> "bin"
                }
            val base = pathSegment?.takeIf { it.isNotBlank() } ?: "unduhku_${System.currentTimeMillis()}"
            return "${base.replace(Regex("[^a-zA-Z0-9._-]"), "_")}.$ext"
        }

        fun guessMimeFromExtension(ext: String): String {
            return when (ext.lowercase()) {
                "mp4" -> "video/mp4"
                "mkv" -> "video/x-matroska"
                "webm" -> "video/webm"
                "mp3" -> "audio/mpeg"
                "m4a" -> "audio/mp4"
                "ogg" -> "audio/ogg"
                "flac" -> "audio/flac"
                "wav" -> "audio/wav"
                "pdf" -> "application/pdf"
                "epub" -> "application/epub+zip"
                "zip" -> "application/zip"
                "jpg", "jpeg" -> "image/jpeg"
                "png" -> "image/png"
                "webp" -> "image/webp"
                else -> "application/octet-stream"
            }
        }

        fun categorize(mimeType: String, fileName: String): MediaCategory {
            val lowerMime = mimeType.lowercase()
            val ext = fileName.substringAfterLast('.', "").lowercase()
            return when {
                lowerMime.startsWith("video/") || ext in setOf("mp4", "mkv", "webm", "mov", "avi") ->
                    MediaCategory.VIDEO
                lowerMime.startsWith("audio/") || ext in setOf("mp3", "m4a", "aac", "ogg", "flac", "wav") ->
                    MediaCategory.AUDIO
                lowerMime.startsWith("image/") || ext in setOf("jpg", "jpeg", "png", "webp", "gif") ->
                    MediaCategory.IMAGE
                lowerMime.contains("pdf") || lowerMime.contains("epub") || lowerMime.contains("text/") ||
                    ext in setOf("pdf", "epub", "doc", "docx", "txt") ->
                    MediaCategory.DOCUMENT
                lowerMime.contains("zip") || lowerMime.contains("rar") || ext in setOf("zip", "rar", "7z", "tar", "gz") ->
                    MediaCategory.ARCHIVE
                else -> MediaCategory.OTHER
            }
        }
    }
}
