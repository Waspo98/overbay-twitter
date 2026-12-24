package app.overbay.twitter.video

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.overbay.twitter.ui.settings.AppIcons
import app.overbay.twitter.ui.theme.TwitterBlue
import java.util.Locale

@Composable
internal fun NativeVideoControls(
    visible: Boolean,
    isPlaying: Boolean,
    isEnded: Boolean,
    isBuffering: Boolean,
    isMuted: Boolean,
    isGif: Boolean,
    playbackSpeed: Float,
    authorHandle: String,
    positionMs: Long,
    durationMs: Long,
    canDownload: Boolean,
    onClose: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onToggleMute: () -> Unit,
    onCycleSpeed: () -> Unit,
    onDownload: () -> Unit,
    onSeekStart: (Long) -> Unit,
    onSeekChange: (Long) -> Unit,
    onSeekFinished: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    Box(modifier = modifier.fillMaxSize()) {
        if (isBuffering) {
            CircularProgressIndicator(
                color = Color.White,
                strokeWidth = 3.dp,
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(44.dp)
            )
        }

        AnimatedVisibility(
            visible = visible,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.fillMaxSize()
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                // Top scrim & bar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopCenter)
                        .background(
                            Brush.verticalGradient(
                                listOf(Color.Black.copy(alpha = 0.72f), Color.Transparent)
                            )
                        )
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    IconButton(onClick = onClose) {
                        Icon(AppIcons.Close, contentDescription = "Close video", tint = Color.White)
                    }
                    if (authorHandle.isNotBlank()) {
                        Text(
                            text = "@$authorHandle",
                            color = Color.White,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1
                        )
                    }
                    Spacer(modifier = Modifier.weight(1f))
                    if (!isGif) {
                        Surface(
                            color = Color.White.copy(alpha = 0.16f),
                            shape = RoundedCornerShape(999.dp),
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .clickable(onClick = onCycleSpeed)
                        ) {
                            Text(
                                text = formatSpeed(playbackSpeed),
                                color = Color.White,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                            )
                        }
                        IconButton(onClick = onToggleMute) {
                            Icon(
                                imageVector = if (isMuted) VideoIcons.VolumeOff else VideoIcons.VolumeUp,
                                contentDescription = if (isMuted) "Unmute" else "Mute",
                                tint = Color.White
                            )
                        }
                    }
                    if (canDownload) {
                        IconButton(onClick = onDownload) {
                            Icon(AppIcons.Download, contentDescription = "Download video", tint = Color.White)
                        }
                    }
                }

                // Center Play / Pause / Replay button
                if (!isBuffering) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .size(68.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.56f))
                            .clickable(onClick = onTogglePlayPause),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = when {
                                isEnded -> VideoIcons.Replay
                                isPlaying -> VideoIcons.Pause
                                else -> VideoIcons.PlayArrow
                            },
                            contentDescription = when {
                                isEnded -> "Replay"
                                isPlaying -> "Pause"
                                else -> "Play"
                            },
                            tint = Color.White,
                            modifier = Modifier.size(38.dp)
                        )
                    }
                }

                // Bottom scrim & scrub bar
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.BottomCenter)
                        .background(
                            Brush.verticalGradient(
                                listOf(Color.Transparent, Color.Black.copy(alpha = 0.78f))
                            )
                        )
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
                        .padding(horizontal = 16.dp, vertical = 10.dp)
                ) {
                    if (isGif) {
                        Surface(
                            color = Color.White.copy(alpha = 0.2f),
                            shape = RoundedCornerShape(6.dp)
                        ) {
                            Text(
                                text = "GIF",
                                color = Color.White,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
                    } else if (durationMs > 0L) {
                        val safePos = positionMs.coerceIn(0L, durationMs)
                        Slider(
                            value = safePos.toFloat(),
                            onValueChange = { next ->
                                onSeekStart(next.toLong())
                                onSeekChange(next.toLong())
                            },
                            onValueChangeFinished = { onSeekFinished(safePos) },
                            valueRange = 0f..durationMs.toFloat(),
                            colors = SliderDefaults.colors(
                                thumbColor = TwitterBlue,
                                activeTrackColor = TwitterBlue,
                                inactiveTrackColor = Color.White.copy(alpha = 0.32f)
                            ),
                            modifier = Modifier.fillMaxWidth()
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(formatTimeMs(safePos), color = Color.White, fontSize = 12.sp)
                            Text(formatTimeMs(durationMs), color = Color.White.copy(alpha = 0.78f), fontSize = 12.sp)
                        }
                    }
                }
            }
        }
    }
}

internal fun formatTimeMs(ms: Long): String {
    val totalSec = (ms.coerceAtLeast(0L) / 1000L)
    val hrs = totalSec / 3600L
    val mins = (totalSec % 3600L) / 60L
    val secs = totalSec % 60L
    return if (hrs > 0L) {
        String.format(Locale.US, "%d:%02d:%02d", hrs, mins, secs)
    } else {
        String.format(Locale.US, "%d:%02d", mins, secs)
    }
}

private fun formatSpeed(speed: Float): String = when {
    speed == 1f -> "1x"
    speed == 1.5f -> "1.5x"
    speed == 2f -> "2x"
    else -> String.format(Locale.US, "%.2gx", speed)
}

private object VideoIcons {
    val PlayArrow: ImageVector = icon("PlayArrow") {
        moveTo(8f, 5.14f); verticalLineTo(18.86f)
        curveTo(8f, 19.65f, 8.87f, 20.13f, 9.54f, 19.7f)
        lineTo(19.68f, 12.84f)
        curveTo(20.27f, 12.45f, 20.27f, 11.55f, 19.68f, 11.16f)
        lineTo(9.54f, 4.3f)
        curveTo(8.87f, 3.87f, 8f, 4.35f, 8f, 5.14f); close()
    }

    val Pause: ImageVector = icon("Pause") {
        moveTo(8f, 19f); curveTo(9.1f, 19f, 10f, 18.1f, 10f, 17f)
        verticalLineTo(7f); curveTo(10f, 5.9f, 9.1f, 5f, 8f, 5f)
        reflectiveCurveTo(6f, 5.9f, 6f, 7f); verticalLineTo(17f)
        curveTo(6f, 18.1f, 6.9f, 19f, 8f, 19f); close()
        moveTo(14f, 7f); verticalLineTo(17f)
        curveTo(14f, 18.1f, 14.9f, 19f, 16f, 19f)
        reflectiveCurveTo(18f, 18.1f, 18f, 17f); verticalLineTo(7f)
        curveTo(18f, 5.9f, 17.1f, 5f, 16f, 5f)
        reflectiveCurveTo(14f, 5.9f, 14f, 7f); close()
    }

    val Replay: ImageVector = icon("Replay") {
        moveTo(12f, 5f); verticalLineTo(2.21f)
        curveTo(12f, 1.76f, 11.46f, 1.54f, 11.15f, 1.86f)
        lineTo(7.35f, 5.65f); curveTo(7.15f, 5.85f, 7.15f, 6.16f, 7.35f, 6.36f)
        lineTo(11.15f, 10.15f); curveTo(11.46f, 10.46f, 12f, 10.24f, 12f, 9.79f)
        verticalLineTo(7f); curveTo(15.31f, 7f, 18f, 9.69f, 18f, 13f)
        reflectiveCurveTo(15.31f, 19f, 12f, 19f); reflectiveCurveTo(6f, 16.31f, 6f, 13f)
        curveTo(6f, 12.45f, 5.55f, 12f, 5f, 12f); reflectiveCurveTo(4f, 12.45f, 4f, 13f)
        curveTo(4f, 17.42f, 7.58f, 21f, 12f, 21f); reflectiveCurveTo(20f, 17.42f, 20f, 13f)
        reflectiveCurveTo(16.42f, 5f, 12f, 5f); close()
    }

    val VolumeUp: ImageVector = icon("VolumeUp") {
        moveTo(3f, 10f); verticalLineTo(14f); curveTo(3f, 14.55f, 3.45f, 15f, 4f, 15f)
        horizontalLineTo(7f); lineTo(10.29f, 18.29f)
        curveTo(10.92f, 18.92f, 12f, 18.47f, 12f, 17.58f); verticalLineTo(6.41f)
        curveTo(12f, 5.52f, 10.92f, 5.07f, 10.29f, 5.7f); lineTo(7f, 9f); horizontalLineTo(4f)
        curveTo(3.45f, 9f, 3f, 9.45f, 3f, 10f); close()
        moveTo(16.5f, 12f); curveTo(16.5f, 10.23f, 15.48f, 8.71f, 14f, 7.97f)
        verticalLineTo(16.02f); curveTo(15.48f, 15.29f, 16.5f, 13.77f, 16.5f, 12f); close()
        moveTo(14f, 4.45f); verticalLineTo(6.51f); curveTo(16.89f, 7.37f, 19f, 10.04f, 19f, 13.2f)
        curveTo(19f, 16.36f, 16.89f, 19.03f, 14f, 19.89f); verticalLineTo(21.95f)
        curveTo(18.01f, 21.04f, 21f, 17.47f, 21f, 13.2f)
        curveTo(21f, 8.93f, 18.01f, 5.36f, 14f, 4.45f); close()
    }

    val VolumeOff: ImageVector = icon("VolumeOff") {
        moveTo(3.63f, 3.63f); curveTo(3.24f, 4.02f, 3.24f, 4.65f, 3.63f, 5.04f)
        lineTo(7.29f, 8.7f); lineTo(7f, 9f); horizontalLineTo(4f)
        curveTo(3.45f, 9f, 3f, 9.45f, 3f, 10f); verticalLineTo(14f)
        curveTo(3f, 14.55f, 3.45f, 15f, 4f, 15f); horizontalLineTo(7f)
        lineTo(10.29f, 18.29f); curveTo(10.92f, 18.92f, 12f, 18.47f, 12f, 17.58f)
        verticalLineTo(13.41f); lineTo(18.96f, 20.37f)
        curveTo(19.35f, 20.76f, 19.98f, 20.76f, 20.37f, 20.37f)
        curveTo(20.76f, 19.98f, 20.76f, 19.35f, 20.37f, 18.96f)
        lineTo(5.04f, 3.63f); curveTo(4.65f, 3.24f, 4.02f, 3.24f, 3.63f, 3.63f); close()
        moveTo(12f, 6.41f); curveTo(12f, 5.52f, 10.92f, 5.07f, 10.29f, 5.7f)
        lineTo(9.41f, 6.58f); lineTo(12f, 9.17f); verticalLineTo(6.41f); close()
    }

    private inline fun icon(name: String, block: PathBuilder.() -> Unit): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f)
            .path(fill = SolidColor(Color.White), pathBuilder = block).build()
}
