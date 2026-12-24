package app.overbay.twitter.video

import android.view.ViewGroup
import android.webkit.CookieManager
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import app.overbay.twitter.bridge.MediaDownloader
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

private val PLAYBACK_SPEEDS = floatArrayOf(1f, 1.25f, 1.5f, 2f)

/**
 * Fullscreen native Android Media3 (ExoPlayer) video overlay with scrub controls, speed toggle,
 * double-tap ±10s seek, vertical swipe-to-dismiss, 1-tap download, and automatic web fallback.
 */
@OptIn(UnstableApi::class)
@Composable
fun NativeVideoPlayerOverlay(
    request: NativeVideoRequest,
    enableDownloader: Boolean,
    onDismiss: (finalPositionMs: Long) -> Unit,
    onPlaybackFailed: (finalPositionMs: Long) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val latestOnDismiss by rememberUpdatedState(onDismiss)
    val latestOnFailed by rememberUpdatedState(onPlaybackFailed)

    var controlsVisible by remember(request) { mutableStateOf(!request.isGif) }
    var isPlaying by remember(request) { mutableStateOf(true) }
    var isEnded by remember(request) { mutableStateOf(false) }
    var isBuffering by remember(request) { mutableStateOf(true) }
    var isMuted by remember(request) { mutableStateOf(request.initiallyMuted) }
    var speedIdx by remember(request) { mutableIntStateOf(0) }
    var positionMs by remember(request) { mutableLongStateOf(request.startPositionMs) }
    var durationMs by remember(request) { mutableLongStateOf(0L) }
    var isScrubbing by remember(request) { mutableStateOf(false) }
    val latestSeekTarget = remember(request) { longArrayOf(request.startPositionMs) }
    var seekBadgeText by remember(request) { mutableStateOf<String?>(null) }
    var seekBadgeToken by remember(request) { mutableIntStateOf(0) }
    var dragOffsetY by remember(request) { mutableFloatStateOf(0f) }

    val exoPlayer = remember(request) {
        val headers = LinkedHashMap<String, String>().apply {
            put("Referer", "https://x.com/")
            CookieManager.getInstance().getCookie(request.url)?.takeIf { it.isNotBlank() }?.let {
                put("Cookie", it)
            }
        }
        val httpFactory = DefaultHttpDataSource.Factory()
            .setAllowCrossProtocolRedirects(true)
            .setDefaultRequestProperties(headers)
        val audioAttrs = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
            .build()

        ExoPlayer.Builder(context.applicationContext)
            .setMediaSourceFactory(DefaultMediaSourceFactory(httpFactory))
            .setAudioAttributes(audioAttrs, !request.isGif)
            .setHandleAudioBecomingNoisy(!request.isGif)
            .build()
            .apply {
                repeatMode = if (request.isGif) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
                volume = if (request.initiallyMuted) 0f else 1f
                setMediaItem(MediaItem.fromUri(request.url))
                if (request.startPositionMs > 0L) {
                    seekTo(request.startPositionMs)
                }
                playWhenReady = true
                prepare()
            }
    }

    DisposableEffect(exoPlayer) {
        var triedFallback = false
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                isBuffering = playbackState == Player.STATE_BUFFERING
                isEnded = playbackState == Player.STATE_ENDED
                val dur = exoPlayer.duration
                if (dur > 0L && dur != C.TIME_UNSET) durationMs = dur
                if (isEnded) controlsVisible = true
            }

            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
            }

            override fun onPlayerError(error: PlaybackException) {
                val fallback = request.fallbackUrl
                if (!triedFallback && !fallback.isNullOrBlank()) {
                    triedFallback = true
                    val resumeAt = exoPlayer.currentPosition.coerceAtLeast(0L)
                    exoPlayer.setMediaItem(MediaItem.fromUri(fallback))
                    if (resumeAt > 0L) exoPlayer.seekTo(resumeAt)
                    exoPlayer.playWhenReady = true
                    exoPlayer.prepare()
                } else {
                    latestOnFailed(exoPlayer.currentPosition.coerceAtLeast(0L))
                }
            }
        }
        exoPlayer.addListener(listener)
        onDispose {
            exoPlayer.removeListener(listener)
            exoPlayer.release()
        }
    }

    DisposableEffect(lifecycleOwner, exoPlayer) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) {
                exoPlayer.pause()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(exoPlayer, isPlaying, isScrubbing) {
        while (true) {
            if (!isScrubbing) {
                val dur = exoPlayer.duration
                if (dur > 0L && dur != C.TIME_UNSET) durationMs = dur
                positionMs = exoPlayer.currentPosition.coerceAtLeast(0L)
                latestSeekTarget[0] = positionMs
            }
            delay(if (isPlaying) 250L else 500L)
        }
    }

    LaunchedEffect(controlsVisible, isPlaying, isScrubbing, isEnded) {
        if (controlsVisible && isPlaying && !isScrubbing && !isEnded) {
            delay(3000L)
            controlsVisible = false
        }
    }

    LaunchedEffect(seekBadgeToken) {
        if (seekBadgeText != null) {
            delay(650L)
            seekBadgeText = null
        }
    }

    val scrimAlpha = (1f - (abs(dragOffsetY) / 700f)).coerceIn(0.35f, 1f)

    BackHandler {
        latestOnDismiss(exoPlayer.currentPosition.coerceAtLeast(0L))
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = scrimAlpha))
            .pointerInput(request, isEnded) {
                detectTapGestures(
                    onTap = { controlsVisible = !controlsVisible },
                    onDoubleTap = { offset ->
                        if (request.isGif) return@detectTapGestures
                        val deltaMs = if (offset.x < size.width / 2f) -10_000L else 10_000L
                        val maxDur = exoPlayer.duration.takeIf { it > 0L && it != C.TIME_UNSET } ?: Long.MAX_VALUE
                        val target = (exoPlayer.currentPosition + deltaMs).coerceIn(0L, maxDur)
                        exoPlayer.seekTo(target)
                        positionMs = target
                        seekBadgeText = if (deltaMs < 0) "-10s" else "+10s"
                        seekBadgeToken++
                    }
                )
            }
            .pointerInput(request) {
                detectVerticalDragGestures(
                    onDragEnd = {
                        if (abs(dragOffsetY) > 180f) {
                            latestOnDismiss(exoPlayer.currentPosition.coerceAtLeast(0L))
                        } else {
                            dragOffsetY = 0f
                        }
                    },
                    onDragCancel = { dragOffsetY = 0f },
                    onVerticalDrag = { _, dragAmount ->
                        dragOffsetY = (dragOffsetY + dragAmount).coerceIn(-480f, 480f)
                    }
                )
            }
    ) {
        AndroidView(
            modifier = Modifier
                .fillMaxSize()
                .offset { IntOffset(0, dragOffsetY.roundToInt()) },
            factory = { ctx ->
                PlayerView(ctx).apply {
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                    useController = false
                    resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                    keepScreenOn = isPlaying
                    player = exoPlayer
                }
            },
            update = { view ->
                if (view.player !== exoPlayer) view.player = exoPlayer
                if (view.keepScreenOn != isPlaying) view.keepScreenOn = isPlaying
            },
            onRelease = { view ->
                view.player = null
            }
        )

        seekBadgeText?.let { badge ->
            Surface(
                color = Color.Black.copy(alpha = 0.68f),
                shape = RoundedCornerShape(999.dp),
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(bottom = 110.dp)
            ) {
                Text(
                    text = badge,
                    color = Color.White,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                )
            }
        }

        NativeVideoControls(
            visible = controlsVisible,
            isPlaying = isPlaying,
            isEnded = isEnded,
            isBuffering = isBuffering,
            isMuted = isMuted,
            isGif = request.isGif,
            playbackSpeed = PLAYBACK_SPEEDS[speedIdx],
            authorHandle = request.authorHandle,
            positionMs = positionMs,
            durationMs = durationMs,
            canDownload = enableDownloader && request.downloadableMp4Url != null,
            onClose = { latestOnDismiss(exoPlayer.currentPosition.coerceAtLeast(0L)) },
            onTogglePlayPause = {
                if (isEnded) {
                    exoPlayer.seekTo(0L)
                    exoPlayer.play()
                } else if (exoPlayer.isPlaying) {
                    exoPlayer.pause()
                } else {
                    exoPlayer.play()
                }
            },
            onToggleMute = {
                val nextMuted = !isMuted
                isMuted = nextMuted
                exoPlayer.volume = if (nextMuted) 0f else 1f
            },
            onCycleSpeed = {
                speedIdx = (speedIdx + 1) % PLAYBACK_SPEEDS.size
                exoPlayer.playbackParameters = PlaybackParameters(PLAYBACK_SPEEDS[speedIdx])
            },
            onDownload = {
                val mp4Url = request.downloadableMp4Url ?: return@NativeVideoControls
                val hint = "twitter_${request.tweetId.ifBlank { System.currentTimeMillis().toString() }}.mp4"
                MediaDownloader.enqueue(context.applicationContext, mp4Url, hint)
                    .onSuccess {
                        Toast.makeText(context, MediaDownloader.successToastMessage, Toast.LENGTH_SHORT).show()
                    }
                    .onFailure { err ->
                        Toast.makeText(context, err.message ?: "Media download failed", Toast.LENGTH_SHORT).show()
                    }
            },
            onSeekChange = { nextMs ->
                isScrubbing = true
                val clamped = if (durationMs > 0L) nextMs.coerceIn(0L, durationMs) else nextMs.coerceAtLeast(0L)
                latestSeekTarget[0] = clamped
                positionMs = clamped
            },
            onSeekFinished = {
                exoPlayer.seekTo(latestSeekTarget[0])
                isScrubbing = false
            }
        )
    }
}
