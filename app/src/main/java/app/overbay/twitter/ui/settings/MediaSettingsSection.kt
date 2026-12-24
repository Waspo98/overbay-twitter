package app.overbay.twitter.ui.settings

import androidx.compose.runtime.Composable
import app.overbay.twitter.model.TwitterModConfig

/**
 * Media, video playback, and external link enhancement toggles inside Mod Settings.
 */
@Composable
internal fun MediaSettingsSection(
    config: TwitterModConfig,
    onUpdate: ((TwitterModConfig) -> TwitterModConfig) -> Unit
) {
    ModSwitchRow(
        title = "Native Fullscreen Video Player",
        subtitle = "Open fullscreen videos in Android's native player for smoother, more reliable playback.",
        checked = config.nativeVideoPlayer,
        onCheckedChange = { checked -> onUpdate { it.copy(nativeVideoPlayer = checked) } }
    )
    ModSwitchRow(
        title = "1-Tap Media Downloader",
        subtitle = "Save highest-bitrate MP4s & full-res photos to Downloads/Twitter.",
        checked = config.enableVideoDownloader,
        onCheckedChange = { checked -> onUpdate { it.copy(enableVideoDownloader = checked) } }
    )
    ModSwitchRow(
        title = "1-Tap Tweet Screenshot",
        subtitle = "Add a capture button next to Share for formatted tweet cards.",
        checked = config.enableTweetScreenshot,
        onCheckedChange = { checked -> onUpdate { it.copy(enableTweetScreenshot = checked) } }
    )
    ModSwitchRow(
        title = "Force Original Quality Images",
        subtitle = "Upgrade full-screen photo viewers to name=orig resolution.",
        checked = config.forceOrigQualityImages,
        onCheckedChange = { checked -> onUpdate { it.copy(forceOrigQualityImages = checked) } }
    )
    ModSwitchRow(
        title = "Unwrap t.co Tracking Links",
        subtitle = "Replace t.co redirects with clean destination URLs (long-press for options).",
        checked = config.unwrapTcoLinks,
        onCheckedChange = { checked -> onUpdate { it.copy(unwrapTcoLinks = checked) } }
    )
    ModSwitchRow(
        title = "Open Links in In-App Tab",
        subtitle = "Use Chrome Custom Tabs instead of switching to your external browser.",
        checked = config.openLinksInCustomTab,
        onCheckedChange = { checked -> onUpdate { it.copy(openLinksInCustomTab = checked) } }
    )
    ModSwitchRow(
        title = "Disable Video Autoplay",
        subtitle = "Pause inline timeline videos and GIFs until tapped.",
        checked = config.disableVideoAutoplay,
        onCheckedChange = { checked -> onUpdate { it.copy(disableVideoAutoplay = checked) } },
        showDivider = false
    )
}
