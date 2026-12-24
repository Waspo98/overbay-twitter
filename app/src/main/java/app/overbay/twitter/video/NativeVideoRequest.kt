package app.overbay.twitter.video

import androidx.compose.runtime.Immutable
import java.net.URI
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Validated request to open a Twitter video or GIF in the native Media3 fullscreen player.
 */
@Immutable
data class NativeVideoRequest(
    val url: String,
    val fallbackUrl: String? = null,
    val tweetId: String = "",
    val startPositionMs: Long = 0L,
    val initiallyMuted: Boolean = false,
    val isGif: Boolean = false,
    val posterUrl: String? = null,
    val authorHandle: String = ""
) {
    /** Best direct MP4 URL suitable for Android DownloadManager, or null if only HLS is available. */
    val downloadableMp4Url: String?
        get() = listOfNotNull(url, fallbackUrl).firstOrNull { isLikelyMp4(it) }

    companion object {
        private val allowedHosts = arrayOf("twimg.com", "x.com", "twitter.com")
        private val json = Json { ignoreUnknownKeys = true }

        @Serializable
        private data class WirePayload(
            val url: String = "",
            val fallbackUrl: String = "",
            val tweetId: String = "",
            val positionMs: Long = 0L,
            val muted: Boolean = false,
            val isGif: Boolean = false,
            val poster: String = "",
            val handle: String = ""
        )

        fun parseJson(rawJson: String): NativeVideoRequest? {
            if (rawJson.isBlank()) return null
            val wire = runCatching { json.decodeFromString<WirePayload>(rawJson) }.getOrNull() ?: return null
            val safePrimary = wire.url.trim().takeIf(::isTrustedVideoUrl)
            val safeFallback = wire.fallbackUrl.trim().takeIf(::isTrustedVideoUrl)
            val effectiveUrl = safePrimary ?: safeFallback ?: return null
            val effectiveFallback = if (safePrimary != null && safeFallback != null && safeFallback != safePrimary) {
                safeFallback
            } else {
                null
            }
            val safePoster = wire.poster.trim().takeIf(::isTrustedVideoUrl)
            val cleanHandle = wire.handle.trim().removePrefix("@")
                .takeIf { it.isNotEmpty() && it.length <= 30 && it.all { ch -> ch.isLetterOrDigit() || ch == '_' } }
                .orEmpty()
            val cleanTweetId = wire.tweetId.trim().takeIf { it.all(Char::isDigit) }.orEmpty()
            return NativeVideoRequest(
                url = effectiveUrl,
                fallbackUrl = effectiveFallback,
                tweetId = cleanTweetId,
                startPositionMs = wire.positionMs.coerceAtLeast(0L),
                initiallyMuted = wire.isGif || wire.muted,
                isGif = wire.isGif,
                posterUrl = safePoster,
                authorHandle = cleanHandle
            )
        }

        fun isTrustedVideoUrl(rawUrl: String): Boolean {
            if (rawUrl.isBlank()) return false
            val uri = runCatching { URI(rawUrl) }.getOrNull() ?: return false
            if (!"https".equals(uri.scheme, ignoreCase = true)) return false
            val host = uri.host?.lowercase().orEmpty()
            if (host.isEmpty()) return false
            return allowedHosts.any { domain ->
                host == domain || host.endsWith(".$domain")
            }
        }

        internal fun isLikelyMp4(rawUrl: String): Boolean {
            val path = runCatching { URI(rawUrl).path.orEmpty().lowercase() }.getOrDefault("")
            return path.endsWith(".mp4") || path.contains(".mp4/")
        }
    }
}
