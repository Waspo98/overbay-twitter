package app.overbay.twitter.webview

import android.os.Handler
import android.os.Looper
import android.view.HapticFeedbackConstants
import android.webkit.CookieManager
import android.webkit.WebView
import org.json.JSONObject
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import app.overbay.twitter.model.TwitterDarkVariant
import app.overbay.twitter.model.TwitterThemeMode
import app.overbay.twitter.ui.theme.TwitterSurfaceTheme
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.resume
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Controller exposed to [app.overbay.twitter.ui.TwitterAppScreen] for navigation, reload,
 * dynamic theme sync, pull-to-refresh gating, haptic feedback, and cache clearing.
 */
class TwitterWebController {
    internal var webView: WebView? = null
    internal var swipeRefresh: SwipeRefreshLayout? = null
    internal var customViewHost: FullscreenCustomViewHost? = null
    internal var onRequestTweetScreenshot: (() -> Unit)? = null
    var lastKnownUrl: String = DEFAULT_HOME_URL
        internal set
    private var pullBlockedByPath = false
    private var pullBlockedByModal = false
    private var themeSyncGeneration = 0
    private var pendingFallbackRunnable: Runnable? = null
    private var pendingFallbackTargetDark: Boolean? = null
    private var pendingRestoreStateJson: String? = null
    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }

    fun reload() {
        val wv = webView ?: return
        if (!shouldReloadInPlace(wv.url)) {
            wv.loadUrl(lastKnownUrl)
        } else {
            wv.reload()
        }
    }

    fun goBack() { webView?.goBack() }

    fun loadUrl(url: String) {
        if (isSafeInternalUrl(url)) lastKnownUrl = url
        webView?.loadUrl(url)
    }

    internal fun captureCurrentUrlIfInternal(): String {
        val candidate = webView?.url
        if (isSafeInternalUrl(candidate)) {
            lastKnownUrl = candidate!!
        } else if (!isSafeInternalUrl(lastKnownUrl)) {
            lastKnownUrl = DEFAULT_HOME_URL
        }
        return lastKnownUrl
    }

    internal fun stageRestoreLocationJson(rawJson: String?) {
        val normalized = normalizeCapturedLocationJson(rawJson)
        pendingRestoreStateJson = normalized
        extractUrlFromLocationJson(normalized)?.let { lastKnownUrl = it }
    }

    internal fun consumePendingRestoreStateJson(): String? {
        val staged = pendingRestoreStateJson
        pendingRestoreStateJson = null
        return staged
    }

    /**
     * Attempts a zero-reload live viewport & layout transition across foldable display changes,
     * preserving scroll position and live timeline state. Returns `true` when X's layout aligns
     * cleanly in-place, or `false` (with location staged for restoration) if WebView recreation
     * is required as a fallback.
     */
    internal suspend fun attemptLiveLayoutTransition(
        expectedWidthDp: Int,
        expectedDensityDpi: Int,
        fallbackExpanded: Boolean
    ): Boolean {
        val wv = webView ?: return false
        val expectedDpr = FoldableLayoutPolicy.expectedDevicePixelRatio(expectedDensityDpi)
        val initialWidthDp = resolveViewportWidthDp(wv, expectedWidthDp, expectedDpr)
        val capturedJson = evaluateJsWithTimeout(
            wv,
            "window.__twCaptureLocation ? window.__twCaptureLocation() : null"
        )
        swipeRefresh?.requestLayout()
        wv.requestLayout()
        wv.invalidate()
        wv.evaluateJavascript(
            "window.__twReflowViewport && window.__twReflowViewport($initialWidthDp);",
            null
        )
        try {
            delay(FoldableLayoutPolicy.LIVE_REFLOW_VERIFY_DELAY_MS)
        } catch (ce: CancellationException) {
            if (webView === wv) {
                wv.evaluateJavascript("window.__twCancelReflow && window.__twCancelReflow();", null)
            }
            throw ce
        }
        if (webView !== wv) return true
        val verifiedWidthDp = resolveViewportWidthDp(wv, expectedWidthDp, expectedDpr)
        val expectWide = FoldableLayoutPolicy.expectsWideViewport(verifiedWidthDp, fallbackExpanded)
        val alignedRaw = evaluateJsWithTimeout(
            wv,
            "Boolean(window.__twCheckLayoutAligned && window.__twCheckLayoutAligned($expectWide, $verifiedWidthDp, $expectedDpr))"
        )
        if (alignedRaw?.trim() == "true") {
            return true
        }
        stageRestoreLocationJson(capturedJson)
        return false
    }

    private fun resolveViewportWidthDp(webView: WebView, fallbackWidthDp: Int, expectedDpr: Float): Int {
        if (webView.width > 0 && expectedDpr > 0f) {
            return (webView.width / expectedDpr).roundToInt()
        }
        return fallbackWidthDp.coerceAtLeast(0)
    }

    private suspend fun evaluateJsWithTimeout(webView: WebView, script: String): String? =
        withTimeoutOrNull(JS_PROBE_TIMEOUT_MS) {
            suspendCancellableCoroutine { cont ->
                webView.evaluateJavascript(script) { value ->
                    if (cont.isActive) cont.resume(value)
                }
            }
        }

    fun clearCacheAndReload() {
        val wv = webView ?: return
        wv.clearCache(true)
        if (!shouldReloadInPlace(wv.url)) wv.loadUrl(lastKnownUrl) else wv.reload()
    }

    fun performLongPressHaptic() { webView?.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS) }

    internal fun attach(webView: WebView, swipeRefresh: SwipeRefreshLayout) {
        this.webView = webView; this.swipeRefresh = swipeRefresh
    }

    internal fun detachIfOwned(ownedWebView: WebView?, ownedSwipeRefresh: SwipeRefreshLayout?) {
        if (ownedWebView != null && webView === ownedWebView) {
            cancelPendingThemeFallback()
            webView = null
        }
        if (ownedSwipeRefresh != null && swipeRefresh === ownedSwipeRefresh) {
            swipeRefresh = null
        }
    }

    internal fun applyThemeColor(colorInt: Int) {
        webView?.setBackgroundColor(colorInt)
        val surfaceTheme = TwitterSurfaceTheme.fromColorInt(colorInt)
        swipeRefresh?.setProgressBackgroundColorSchemeColor(
            when (surfaceTheme) {
                TwitterSurfaceTheme.LIGHT -> 0xFFF7F9F9.toInt()
                TwitterSurfaceTheme.DIM -> 0xFF192734.toInt()
                TwitterSurfaceTheme.LIGHTS_OUT -> 0xFF16181C.toInt()
            }
        )
    }

    internal fun updatePullToRefresh(pathBlocked: Boolean? = null, modalOpen: Boolean? = null) {
        pathBlocked?.let { pullBlockedByPath = it }
        modalOpen?.let { pullBlockedByModal = it }
        swipeRefresh?.isEnabled = !pullBlockedByPath && !pullBlockedByModal
    }

    fun hideCustomView() { customViewHost?.hide() }

    fun detachCustomView() { customViewHost?.detach() }

    fun notifyNativeVideoClosed(tweetId: String, positionMs: Long, fallbackToWeb: Boolean = false) {
        val safeId = JSONObject.quote(tweetId)
        val safePos = positionMs.coerceAtLeast(0L)
        webView?.evaluateJavascript("window.__TW_VIDEO__?.onNativeClosed?.($safeId, $safePos, $fallbackToWeb);", null)
    }

    internal fun syncStartupNightModeCookie(
        mode: TwitterThemeMode,
        isSystemDark: Boolean,
        onReady: () -> Unit
    ) {
        val cm = CookieManager.getInstance()
        val existing = extractNightModeCookie(cm.getCookie(DEFAULT_HOME_URL))
        val target = resolveTargetNightModeCookie(mode, isSystemDark)
        if (existing == target) {
            onReady()
        } else {
            syncNightModeCookies(cm, target, onReady)
        }
    }

    internal fun onObservedSurfaceTheme(observedSurface: TwitterSurfaceTheme) {
        val targetDark = pendingFallbackTargetDark ?: return
        if (observedSurface.isLight != targetDark) {
            cancelPendingThemeFallback()
        }
    }

    private fun cancelPendingThemeFallback() {
        pendingFallbackRunnable?.let { mainHandler.removeCallbacks(it) }
        pendingFallbackRunnable = null
        pendingFallbackTargetDark = null
    }

    internal fun applyThemeMode(
        mode: TwitterThemeMode,
        autoDarkVariant: TwitterDarkVariant,
        isSystemDark: Boolean,
        currentSurfaceProvider: () -> TwitterSurfaceTheme,
        allowReloadFallback: Boolean = true,
        onPreviewColor: (Int) -> Unit = {}
    ) {
        cancelPendingThemeFallback()
        val generation = ++themeSyncGeneration
        val cm = CookieManager.getInstance()
        val existing = extractNightModeCookie(cm.getCookie(DEFAULT_HOME_URL))
        val target = resolveTargetNightModeCookie(mode, isSystemDark)
        val targetDark = isDarkMode(mode, isSystemDark)
        val cookieCommitted = java.util.concurrent.atomic.AtomicBoolean(existing == target)
        val reloadAfterCookie = java.util.concurrent.atomic.AtomicBoolean(false)

        if (existing != target) {
            syncNightModeCookies(cm, target) {
                cookieCommitted.set(true)
                if (reloadAfterCookie.get() && generation == themeSyncGeneration) {
                    reload()
                }
            }
        }

        val currentSurface = currentSurfaceProvider()
        if (!allowReloadFallback || currentSurface.isLight != targetDark) {
            return
        }

        // Wait briefly so X's live matchMedia('prefers-color-scheme') listener can transition
        // without reloading; reload only as fallback if X's page light/dark polarity didn't flip.
        pendingFallbackTargetDark = targetDark
        val fallback = Runnable {
            pendingFallbackRunnable = null
            pendingFallbackTargetDark = null
            if (generation != themeSyncGeneration) return@Runnable
            if (currentSurfaceProvider().isLight != targetDark) return@Runnable

            val previewSurface = resolveTargetSurfaceTheme(mode, isSystemDark, autoDarkVariant)
            applyThemeColor(previewSurface.backgroundColorInt)
            onPreviewColor(previewSurface.backgroundColorInt)
            if (cookieCommitted.get()) {
                reload()
            } else {
                reloadAfterCookie.set(true)
            }
        }
        pendingFallbackRunnable = fallback
        mainHandler.postDelayed(fallback, THEME_FALLBACK_RELOAD_DELAY_MS)
    }

    private fun syncNightModeCookies(
        cookieManager: CookieManager,
        nightModeValue: String,
        onCommitted: (() -> Unit)? = null
    ) {
        val writes = listOf(
            "https://x.com" to "night_mode=$nightModeValue; Path=/; Max-Age=31536000; Secure",
            "https://x.com" to "night_mode=$nightModeValue; Path=/; Domain=.x.com; Max-Age=31536000; Secure",
            "https://twitter.com" to "night_mode=$nightModeValue; Path=/; Domain=.twitter.com; Max-Age=31536000; Secure"
        )
        val remaining = AtomicInteger(writes.size)
        writes.forEach { (url, cookie) ->
            cookieManager.setCookie(url, cookie) {
                if (remaining.decrementAndGet() == 0) {
                    if (onCommitted != null) {
                        if (Looper.myLooper() == Looper.getMainLooper()) {
                            onCommitted()
                        } else {
                            mainHandler.post(onCommitted)
                        }
                    }
                    cookieManager.flush()
                }
            }
        }
    }

    companion object {
        const val DEFAULT_HOME_URL = "https://x.com/home"
        private const val THEME_FALLBACK_RELOAD_DELAY_MS = 380L
        private const val JS_PROBE_TIMEOUT_MS = 750L
        private val NIGHT_MODE_COOKIE_REGEX = Regex("""(?:^|;\s*)night_mode=([012])(?:\s*;|$)""")
        private val CAPTURED_URL_REGEX = Regex(""""url"\s*:\s*"((?:[^"\\]|\\.)*)"""")

        internal fun normalizeCapturedLocationJson(rawJson: String?): String? {
            val trimmed = rawJson?.trim() ?: return null
            if (trimmed.isEmpty() || trimmed == "null" || trimmed == "undefined") return null
            if (!trimmed.startsWith("{") || !trimmed.endsWith("}")) return null
            return trimmed
        }

        internal fun extractUrlFromLocationJson(locationJson: String?): String? {
            val normalized = normalizeCapturedLocationJson(locationJson) ?: return null
            val match = CAPTURED_URL_REGEX.find(normalized) ?: return null
            val unescaped = match.groupValues[1].replace("\\/", "/")
            return unescaped.takeIf { isSafeInternalUrl(it) }
        }

        internal fun extractNightModeCookie(cookieHeader: String?): String? {
            if (cookieHeader.isNullOrBlank()) return null
            return NIGHT_MODE_COOKIE_REGEX.find(cookieHeader)?.groupValues?.getOrNull(1)
        }

        internal fun isDarkMode(mode: TwitterThemeMode, isSystemDark: Boolean): Boolean {
            return when (mode) {
                TwitterThemeMode.LIGHT -> false
                TwitterThemeMode.DIM, TwitterThemeMode.LIGHTS_OUT -> true
                TwitterThemeMode.AUTO -> isSystemDark
            }
        }

        internal fun resolveTargetNightModeCookie(
            mode: TwitterThemeMode,
            isSystemDark: Boolean
        ): String {
            return if (isDarkMode(mode, isSystemDark)) "2" else "0"
        }

        internal fun resolveTargetSurfaceTheme(
            mode: TwitterThemeMode,
            isSystemDark: Boolean,
            autoDarkVariant: TwitterDarkVariant = TwitterDarkVariant.LIGHTS_OUT
        ): TwitterSurfaceTheme {
            return when (mode) {
                TwitterThemeMode.LIGHT -> TwitterSurfaceTheme.LIGHT
                TwitterThemeMode.DIM -> TwitterSurfaceTheme.DIM
                TwitterThemeMode.LIGHTS_OUT -> TwitterSurfaceTheme.LIGHTS_OUT
                TwitterThemeMode.AUTO -> when {
                    !isSystemDark -> TwitterSurfaceTheme.LIGHT
                    autoDarkVariant == TwitterDarkVariant.DIM -> TwitterSurfaceTheme.DIM
                    else -> TwitterSurfaceTheme.LIGHTS_OUT
                }
            }
        }

        internal fun shouldReloadInPlace(currentUrl: String?): Boolean = isSafeInternalUrl(currentUrl)

        internal fun isSafeInternalUrl(url: String?): Boolean {
            if (url.isNullOrBlank()) return false
            if (!url.startsWith("https://", ignoreCase = true)) return false
            val hostStart = 8
            var hostEnd = url.length
            for (i in hostStart until url.length) {
                val ch = url[i]
                if (ch == '/' || ch == ':' || ch == '?' || ch == '#') {
                    hostEnd = i
                    break
                }
            }
            if (hostEnd <= hostStart) return false
            val host = url.substring(hostStart, hostEnd)
            return TwitterRequestBlocker.isInternalTwitterHost(host)
        }

        internal fun shouldReloadForThemeMode(
            mode: TwitterThemeMode,
            isSystemDark: Boolean,
            currentSurface: TwitterSurfaceTheme
        ): Boolean {
            return currentSurface.isLight == isDarkMode(mode, isSystemDark)
        }
    }
}

internal fun isPullRefreshBlockedPath(url: String?): Boolean {
    if (url.isNullOrEmpty()) return false
    val schemeSep = url.indexOf("://")
    val pathStart = if (schemeSep > 0) url.indexOf('/', schemeSep + 3) else url.indexOf('/')
    if (pathStart < 0) return false
    return url.startsWith("/messages", pathStart) ||
        url.startsWith("/i/chat", pathStart) ||
        url.startsWith("/compose", pathStart)
}
