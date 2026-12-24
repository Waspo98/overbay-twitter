package app.overbay.twitter.model

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

/**
 * Synchronous SharedPreferences-backed repository for [TwitterModConfig].
 *
 * Synchronous cold-start reads guarantee the active config JSON is available before
 * WebViewCompat registers DOCUMENT_START scripts and loads https://x.com.
 */
class TwitterConfigRepository(
    private val prefs: SharedPreferences
) {
    constructor(context: Context) : this(
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    )

    private val _config = MutableStateFlow(loadInitial())
    val config: StateFlow<TwitterModConfig> = _config.asStateFlow()

    private val _detectedHomeFeeds = MutableStateFlow(loadDetectedFeeds())
    val detectedHomeFeeds: StateFlow<List<DetectedHomeFeed>> = _detectedHomeFeeds.asStateFlow()

    private val _lastThemeColor = MutableStateFlow(loadLastThemeColor())
    val lastThemeColor: StateFlow<Int?> = _lastThemeColor.asStateFlow()

    private fun loadInitial(): TwitterModConfig {
        val raw = prefs.getString(KEY_CONFIG_JSON, null) ?: return TwitterModConfig()
        return decodeConfigJson(raw)
    }

    private fun loadDetectedFeeds(): List<DetectedHomeFeed> {
        val raw = prefs.getString(KEY_DETECTED_FEEDS_JSON, null) ?: return DetectedHomeFeed.DEFAULTS
        val decoded = runCatching { json.decodeFromString<List<DetectedHomeFeed>>(raw) }.getOrNull()
        return DetectedHomeFeed.normalizeList(decoded.orEmpty())
    }

    private fun loadLastThemeColor(): Int? {
        return if (prefs.contains(KEY_LAST_THEME_COLOR)) {
            prefs.getInt(KEY_LAST_THEME_COLOR, 0)
        } else {
            null
        }
    }

    fun updateLastThemeColor(colorInt: Int) {
        if (_lastThemeColor.value == colorInt) return
        _lastThemeColor.value = colorInt
        prefs.edit { putInt(KEY_LAST_THEME_COLOR, colorInt) }
    }

    fun updateConfig(transform: (TwitterModConfig) -> TwitterModConfig) {
        val updated = transform(_config.value)
        if (updated == _config.value) return
        _config.value = updated
        persist(updated)
    }

    fun updateDetectedHomeFeedsFromJson(rawJson: String) {
        val parsed = runCatching {
            val arr = json.parseToJsonElement(rawJson) as? JsonArray ?: return
            buildList(arr.size) {
                for (elem in arr) {
                    val obj = elem as? JsonObject ?: continue
                    val name = (obj["name"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
                    if (name.isEmpty()) continue
                    val kind = when ((obj["kind"] as? JsonPrimitive)?.contentOrNull?.lowercase()) {
                        "core" -> HomeFeedKind.CORE
                        "list" -> HomeFeedKind.LIST
                        else -> HomeFeedKind.SUGGESTED
                    }
                    add(DetectedHomeFeed(name, kind))
                }
            }
        }.getOrNull() ?: return
        val normalized = DetectedHomeFeed.normalizeList(parsed)
        if (normalized == _detectedHomeFeeds.value) return
        _detectedHomeFeeds.value = normalized
        prefs.edit { putString(KEY_DETECTED_FEEDS_JSON, json.encodeToString(normalized)) }
    }

    fun toggleHomeFeedVisibility(feed: DetectedHomeFeed, visible: Boolean) {
        updateConfig { current ->
            val name = feed.name.trim()
            val hiddenWithout = current.hiddenHomeFeeds.filterNot { it.equals(name, ignoreCase = true) }
            val pinnedWithout = current.pinnedHomeFeeds.filterNot { it.equals(name, ignoreCase = true) }
            val updated = if (visible) {
                val nextPinned = if (feed.kind == HomeFeedKind.SUGGESTED) pinnedWithout + name else pinnedWithout
                current.copy(hiddenHomeFeeds = hiddenWithout, pinnedHomeFeeds = nextPinned)
            } else {
                current.copy(hiddenHomeFeeds = hiddenWithout + name, pinnedHomeFeeds = pinnedWithout)
            }
            if (!visible && updated.defaultHomeFeed.equals(name, ignoreCase = true)) {
                val fallback = updated.orderedHomeFeeds(_detectedHomeFeeds.value)
                    .firstOrNull { updated.isHomeFeedVisible(it) }?.name ?: updated.defaultHomeFeed
                updated.copy(defaultHomeFeed = fallback)
            } else {
                updated
            }
        }
    }

    fun setStripSuggestedHomeFeeds(strip: Boolean) {
        updateConfig { current ->
            val next = current.copy(stripSuggestedHomeFeeds = strip)
            if (!strip) return@updateConfig next
            val ordered = next.orderedHomeFeeds(_detectedHomeFeeds.value)
            val visible = ordered.filter { next.isHomeFeedVisible(it) }
            if (visible.isNotEmpty()) {
                return@updateConfig if (visible.any { it.name.equals(next.defaultHomeFeed, ignoreCase = true) }) {
                    next
                } else {
                    next.copy(defaultHomeFeed = visible.first().name)
                }
            }
            val activeSuggested = ordered.firstOrNull {
                it.kind == HomeFeedKind.SUGGESTED && it.name.equals(next.defaultHomeFeed, ignoreCase = true)
            }
            if (activeSuggested != null) {
                next.copy(
                    hiddenHomeFeeds = next.hiddenHomeFeeds.filterNot { it.equals(activeSuggested.name, ignoreCase = true) },
                    pinnedHomeFeeds = if (next.pinnedHomeFeeds.any { it.equals(activeSuggested.name, ignoreCase = true) }) {
                        next.pinnedHomeFeeds
                    } else {
                        next.pinnedHomeFeeds + activeSuggested.name
                    }
                )
            } else {
                val fallback = ordered.firstOrNull { it.kind == HomeFeedKind.CORE } ?: ordered.firstOrNull()
                    ?: return@updateConfig next
                next.copy(
                    defaultHomeFeed = fallback.name,
                    hiddenHomeFeeds = next.hiddenHomeFeeds.filterNot { it.equals(fallback.name, ignoreCase = true) }
                )
            }
        }
    }

    fun moveHomeFeed(feedName: String, delta: Int) {
        if (delta == 0) return
        updateConfig { current ->
            val ordered = current.orderedHomeFeeds(_detectedHomeFeeds.value).map { it.name }.toMutableList()
            val idx = ordered.indexOfFirst { it.equals(feedName, ignoreCase = true) }
            val targetIdx = idx + delta
            if (idx < 0 || targetIdx !in ordered.indices) return@updateConfig current
            val moved = ordered.removeAt(idx)
            ordered.add(targetIdx, moved)
            current.copy(homeFeedOrder = ordered)
        }
    }

    fun setDefaultHomeFeed(feedName: String) {
        updateConfig { current ->
            val trimmed = feedName.trim()
            if (trimmed.isEmpty()) return@updateConfig current
            val targetFeed = _detectedHomeFeeds.value.firstOrNull { it.name.equals(trimmed, ignoreCase = true) }
            val nextHidden = current.hiddenHomeFeeds.filterNot { it.equals(trimmed, ignoreCase = true) }
            val nextPinned = if (targetFeed?.kind == HomeFeedKind.SUGGESTED &&
                current.pinnedHomeFeeds.none { it.equals(trimmed, ignoreCase = true) }
            ) {
                current.pinnedHomeFeeds + trimmed
            } else {
                current.pinnedHomeFeeds
            }
            current.copy(
                defaultHomeFeed = trimmed,
                hiddenHomeFeeds = nextHidden,
                pinnedHomeFeeds = nextPinned
            )
        }
    }

    fun addMutePattern(rawPattern: String): Boolean {
        val cleaned = rawPattern.trim()
        if (TwitterModConfig.validateMutePattern(cleaned) != null) return false
        val current = _config.value.mutedPatterns
        if (current.any { it.equals(cleaned, ignoreCase = true) }) return false
        updateConfig { it.copy(mutedPatterns = current + cleaned) }
        return true
    }

    fun removeMutePattern(pattern: String) {
        updateConfig { current ->
            current.copy(mutedPatterns = current.mutedPatterns.filterNot { it == pattern })
        }
    }

    fun resetDefaults() {
        val defaults = TwitterModConfig()
        if (_config.value == defaults) return
        _config.value = defaults
        persist(defaults)
    }

    fun toJsonString(value: TwitterModConfig = _config.value): String {
        return json.encodeToString(value)
    }

    private fun persist(value: TwitterModConfig) {
        prefs.edit { putString(KEY_CONFIG_JSON, json.encodeToString(value)) }
    }

    companion object {
        private const val PREFS_NAME = "twitter_mod_prefs"
        private const val KEY_CONFIG_JSON = "config_json"
        private const val KEY_DETECTED_FEEDS_JSON = "detected_home_feeds_json"
        private const val KEY_LAST_THEME_COLOR = "last_theme_color_int"

        @Volatile
        private var instance: TwitterConfigRepository? = null

        fun getInstance(context: Context): TwitterConfigRepository {
            return instance ?: synchronized(this) {
                instance ?: TwitterConfigRepository(context.applicationContext).also { instance = it }
            }
        }

        fun warmUpPrefs(context: Context) {
            context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        }

        internal val json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }

        internal fun decodeConfigJson(raw: String): TwitterModConfig {
            return runCatching {
                val parsed = json.decodeFromString<TwitterModConfig>(raw)
                if (!raw.contains("hideForYouTab")) return@runCatching parsed
                val obj = json.parseToJsonElement(raw) as? JsonObject ?: return@runCatching parsed
                val legacyHideForYou = obj["hideForYouTab"]?.jsonPrimitive?.booleanOrNull == true
                if (legacyHideForYou && "hiddenHomeFeeds" !in obj) {
                    val hidden = parsed.hiddenHomeFeeds.ifEmpty { listOf("For you") }
                    val fallbackFeed = if (parsed.defaultHomeFeed.equals("For you", ignoreCase = true)) {
                        "Following"
                    } else {
                        parsed.defaultHomeFeed
                    }
                    parsed.copy(hiddenHomeFeeds = hidden, defaultHomeFeed = fallbackFeed)
                } else {
                    parsed
                }
            }.getOrDefault(TwitterModConfig())
        }
    }
}
