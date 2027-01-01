package io.github.tancan1998.xviewtv

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.*
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.*
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.tv.material3.*
import io.github.tancan1998.xviewtv.core.designsystem.*
import io.github.tancan1998.xviewtv.core.designsystem.R as UiR
import io.github.tancan1998.xviewtv.core.domain.*
import io.github.tancan1998.xviewtv.core.domain.PlaybackSwipePolicy
import io.github.tancan1998.xviewtv.core.domain.SwipeDirection
import io.github.tancan1998.xviewtv.core.domain.SwipeOutcome
import io.github.tancan1998.xviewtv.core.model.*
import io.github.tancan1998.xviewtv.core.network.*
import io.github.tancan1998.xviewtv.feature.home.PlayerActions
import io.github.tancan1998.xviewtv.feature.home.likeSummary
import kotlinx.coroutines.delay
import okhttp3.OkHttpClient

@Composable
internal fun MediaViewer(post: Post, posts: List<Post>, config: ProxyConfig, back: () -> Unit,
    onQueueLow: () -> Unit = {},
    actions: PlayerActions = PlayerActions(),
    translator: PostTranslator? = null,
    language: String = "en",
    resume: ResumePositions = remember { ResumePositions() },
    avatar: @Composable (String?, Modifier) -> Unit = { _, _ -> }) {
    val ui = rememberStrings()
    val tv = isTelevision()
    val rawContext = LocalContext.current
    val context = rawContext.applicationContext
    val preferences = remember { AppPreferences(context) }
    // The queue follows the live filtered feed instead of being locked to the opening snapshot.
    val queue = remember(posts, post.id) {
        val list = PlaybackPolicy.queue(posts.ifEmpty { listOf(post) })
        if (list.none { it.post.id == post.id }) PlaybackPolicy.queue(listOf(post)) else list
    }
    var index by rememberSaveable(post.id) { mutableIntStateOf(queue.indexOfFirst { it.post.id == post.id }.coerceAtLeast(0)) }
    val safeIndex = index.coerceIn(0, (queue.size - 1).coerceAtLeast(0))
    val entry = queue.getOrNull(safeIndex)
    val previous = PlaybackPolicy.adjacentVideo(queue, safeIndex, -1)
    val next = PlaybackPolicy.adjacentVideo(queue, safeIndex, 1)
    // Near the end of the loaded queue: ask the host for the next page; new videos are appended live.
    LaunchedEffect(queue.size, safeIndex) {
        if (queue.isNotEmpty() && queue.lastIndex - safeIndex <= 2) onQueueLow()
    }
    var endBehavior by remember { mutableStateOf(preferences.endBehavior()) }
    var speed by remember { mutableFloatStateOf(preferences.playbackSpeed()) }
    var qualityPreference by remember { mutableStateOf(preferences.qualityPreference()) }
    val changeQualityPreference: (QualityPreference) -> Unit = { value ->
        qualityPreference = value
        preferences.saveQualityPreference(value)
    }
    val entryKey = entry?.let { "${it.post.id}:${it.media.id}" }
    val cancelEnd = remember(entryKey) { mutableStateOf<(() -> Unit)?>(null) }
    // One connection pool and one ExoPlayer per MediaViewer session: switching videos only swaps
    // the media item, keeping the decoder and surface warm instead of rebuilding a black screen.
    val sharedClient = remember(config) {
        NetworkPolicy.client(config).newBuilder().readTimeout(25, java.util.concurrent.TimeUnit.SECONDS)
            .callTimeout(0, java.util.concurrent.TimeUnit.SECONDS).build()
    }
    val sharedPlayer = remember(config) {
        buildPlayer(context, sharedClient, preferences.seekBack(), preferences.seekForward())
    }
    DisposableEffect(sharedPlayer) {
        if (BuildConfig.DEBUG) PlayerDiagnostics.active.incrementAndGet()
        onDispose {
            if (BuildConfig.DEBUG) PlayerDiagnostics.active.decrementAndGet()
            sharedPlayer.stop(); sharedPlayer.clearMediaItems(); sharedPlayer.release()
            NetworkPolicy.dispose(sharedClient)
        }
    }
    val changeEndBehavior: (EndBehavior) -> Unit = { value ->
        endBehavior = value
        preferences.saveEndBehavior(value)
    }
    val changeSpeed: (Float) -> Unit = { value ->
        speed = value
        preferences.savePlaybackSpeed(value)
    }
    val exit: () -> Unit = { val cancel = cancelEnd.value; if (cancel != null) cancel() else back() }
    if (tv) {
        BackHandler { exit() }
        val attachment = entry?.media
        if (entry != null && attachment != null && attachment !is Photo) key(entry.post.id, attachment.id) {
            OpenSourcePlayer(sharedPlayer, attachment, preferences.seekBack(), preferences.seekForward(),
                resumeKey = "${entry.post.id}:${attachment.id}", resume = resume,
                speed = speed, onSpeed = changeSpeed, endBehavior = endBehavior, onEndBehavior = changeEndBehavior,
                qualityPreference = qualityPreference, onQualityPreference = changeQualityPreference,
                post = entry.post, translator = translator, language = language, queueLabel = "", avatar = avatar,
                tvTitle = ui(UiR.string.player_queue, entry.post.author.username, safeIndex + 1, queue.size),
                onBack = exit, onPrevious = previous?.let { { index = it } }, onNext = next?.let { { index = it } },
                nextPost = next?.let { queue[it].post },
                likeState = LikePolicy.state(entry.post, actions.likeStates),
                likePending = actions.likePending.contains(entry.post.id),
                onToggleLike = { actions.toggleLike(entry.post) },
                registerCancel = { cancelEnd.value = it })
        }
        return
    }
    BackHandler { exit() }
    // Phone playback owns the whole window: hide system bars, allow orientation flip and restore both on exit.
    val activity = remember(rawContext) { rawContext.findActivity() }
    val flipRestore = remember { mutableStateOf<Int?>(null) }
    DisposableEffect(activity) {
        val window = activity?.window
        if (window != null) applyImmersive(window, true)
        onDispose {
            if (window != null) applyImmersive(window, false)
            val restore = flipRestore.value
            flipRestore.value = null
            if (activity != null && restore != null) activity.requestedOrientation = restore
        }
    }
    val landscape = LocalConfiguration.current.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
    val flipOrientation: () -> Unit = {
        activity?.let { host ->
            if (flipRestore.value == null) flipRestore.value = host.requestedOrientation
            host.requestedOrientation = if (landscape) android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
                else android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
    }
    Box(Modifier.fillMaxSize().background(XViewColors.player)) {
        val current = entry
        if (current == null) Text(ui(UiR.string.media_unavailable), Modifier.align(Alignment.Center), color = XViewColors.text)
        else when (val attachment = current.media) {
            is Photo -> Text(ui(UiR.string.media_unavailable), Modifier.align(Alignment.Center), color = XViewColors.text)
            else -> key(current.post.id, attachment.id) {
                OpenSourcePlayer(sharedPlayer, attachment, preferences.seekBack(), preferences.seekForward(),
                    resumeKey = "${current.post.id}:${attachment.id}", resume = resume,
                    speed = speed, onSpeed = changeSpeed, endBehavior = endBehavior, onEndBehavior = changeEndBehavior,
                    qualityPreference = qualityPreference, onQualityPreference = changeQualityPreference,
                    post = current.post, translator = translator, language = language,
                    queueLabel = ui(UiR.string.player_queue, current.post.author.username, safeIndex + 1, queue.size),
                    avatar = avatar,
                    landscape = landscape, onFlipOrientation = if (activity != null) flipOrientation else null,
                    onBack = exit, onPrevious = previous?.let { { index = it } }, onNext = next?.let { { index = it } },
                    nextPost = next?.let { queue[it].post },
                    onOpenAuthor = { actions.openAuthor(current.post.author) },
                    likeState = LikePolicy.state(current.post, actions.likeStates),
                    likePending = actions.likePending.contains(current.post.id),
                    onToggleLike = { actions.toggleLike(current.post) },
                    registerCancel = { cancelEnd.value = it })
            }
        }
    }
}

@androidx.annotation.OptIn(UnstableApi::class)
private fun buildPlayer(context: Context, client: OkHttpClient, rewind: Int, forward: Int): ExoPlayer {
    // Codec capability filtering remains with Media3; stable sorting keeps platform order within each group.
    val selector = MediaCodecSelector { mime, secure, tunneling ->
        MediaCodecUtil.getDecoderInfos(mime, secure, tunneling).sortedByDescending { it.hardwareAccelerated }
    }
    val renderers = DefaultRenderersFactory(context).setMediaCodecSelector(selector)
        .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_OFF).setEnableDecoderFallback(true)
    return ExoPlayer.Builder(context, renderers)
        .setSeekBackIncrementMs(rewind * 1000L).setSeekForwardIncrementMs(forward * 1000L)
        .setLoadControl(DefaultLoadControl.Builder().setBufferDurationsMs(5000, 15000, 750, 1500)
            .setTargetBufferBytes(16 * 1024 * 1024).setPrioritizeTimeOverSizeThresholds(false).build())
        .setMediaSourceFactory(DefaultMediaSourceFactory(OkHttpDataSource.Factory(client)))
        .build()
}

private enum class PhonePanel { NONE, CONTROLS }

/**
 * One media attachment driven by the shared ExoPlayer. Switching entries only replaces the media
 * item; position polling runs inside the TV progress bar while controls are visible, so playback
 * never recomposes the whole tree every half second.
 */
@androidx.annotation.OptIn(UnstableApi::class)
@Composable
private fun OpenSourcePlayer(
    player: ExoPlayer,
    media: MediaAttachment, rewind: Int, forward: Int,
    resumeKey: String, resume: ResumePositions,
    speed: Float, onSpeed: (Float) -> Unit,
    endBehavior: EndBehavior, onEndBehavior: (EndBehavior) -> Unit,
    qualityPreference: QualityPreference, onQualityPreference: (QualityPreference) -> Unit = {},
    post: Post?, translator: PostTranslator?, language: String, queueLabel: String,
    avatar: @Composable (String?, Modifier) -> Unit,
    tvTitle: String = "", onBack: () -> Unit = {}, onPrevious: (() -> Unit)? = null, onNext: (() -> Unit)? = null,
    nextPost: Post? = null,
    onOpenAuthor: (() -> Unit)? = null,
    landscape: Boolean = false, onFlipOrientation: (() -> Unit)? = null,
    likeState: LikeState? = null, likePending: Boolean = false, onToggleLike: (() -> Unit)? = null,
    registerCancel: ((() -> Unit)?) -> Unit = {},
) {
    val ui = rememberStrings()
    val context = LocalContext.current.applicationContext
    val tv = isTelevision()
    val variants = when (media) { is Video -> media.variants; is AnimatedGif -> media.variants; else -> emptyList() }
    val mp4 = remember(media.id) {
        variants.filter { it.mimeType == "video/mp4" }.sortedBy { it.bitrate ?: 0 }.distinctBy { it.url }
    }
    val hls = variants.firstOrNull { it.mimeType.contains("mpegurl", true) }
    val resumeAt = remember(media.id, resumeKey) { ResumePolicy.resumeTarget(resume.get(resumeKey), 0) ?: 0L }
    val initialQuality = remember(media.id, mp4, hls) {
        when (qualityPreference) {
            QualityPreference.AUTO -> if (hls != null) -1
                else mp4.indexOfLast { (it.bitrate ?: 0) <= 4_000_000 }.takeIf { it >= 0 } ?: if (mp4.isEmpty()) -1 else mp4.lastIndex
            QualityPreference.HIGHEST -> if (mp4.isNotEmpty()) mp4.lastIndex else -1
            QualityPreference.DATA_SAVER -> if (mp4.isNotEmpty()) 0 else -1
        }
    }
    var quality by remember(media.id) { mutableIntStateOf(initialQuality) }
    fun sourceFor(value: Int): VideoVariant? = when {
        value in mp4.indices -> mp4[value]
        hls != null -> hls
        else -> mp4.lastOrNull()
    }
    var error by remember { mutableStateOf("") }
    var boost by remember { mutableStateOf<Float?>(null) }
    var feedback by remember { mutableStateOf("") }
    var feedbackSerial by remember { mutableIntStateOf(0) }
    var view by remember { mutableStateOf<GesturePlayerView?>(null) }
    var playing by remember { mutableStateOf(true) }
    var countdown by remember { mutableIntStateOf(0) }
    var resumeNotice by remember { mutableStateOf("") }
    var controlsVisible by remember { mutableStateOf(true) }
    var panel by remember { mutableStateOf(PhonePanel.NONE) }
    var captionExpanded by remember(media.id) { mutableStateOf(false) }
    var buffering by remember { mutableStateOf(player.playbackState == Player.STATE_BUFFERING) }
    var showBuffering by remember { mutableStateOf(false) }
    // Phone self-drawn control state: progress polling only runs while the overlay is open.
    var seeking by remember { mutableStateOf(false) }
    var position by remember { mutableLongStateOf(0) }
    var duration by remember { mutableLongStateOf(0) }
    var buffered by remember { mutableLongStateOf(0) }
    var seekFraction by remember { mutableStateOf<Float?>(null) }
    var controlsActivity by remember { mutableIntStateOf(0) }
    var swipeHint by remember { mutableIntStateOf(0) }
    var edgeNotice by remember { mutableStateOf("") }
    val currentUi by rememberUpdatedState(ui)
    val latestNext by rememberUpdatedState(onNext)
    val latestBehavior by rememberUpdatedState(endBehavior)
    val latestRegister by rememberUpdatedState(registerCancel)
    val latestSpeed by rememberUpdatedState(speed)
    val overlayVisible = controlsVisible || panel != PhonePanel.NONE || countdown > 0 || captionExpanded
    LaunchedEffect(feedbackSerial) { if (feedback.isNotEmpty()) { delay(900); feedback = "" } }
    // Swap the media item on the existing player: no decoder rebuild, no black-screen restart.
    LaunchedEffect(media.id) {
        val source = sourceFor(initialQuality)
        if (source != null && WebTimelineParser.safeUrl(source.url) != null) {
            player.setMediaItem(MediaItem.Builder().setUri(source.url).setMimeType(source.mimeType).build(), resumeAt)
            player.setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
            player.repeatMode = if (PlaybackPolicy.loops(endBehavior, media is AnimatedGif)) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
            player.setPlaybackSpeed(PlaybackPolicy.speed(speed))
            player.prepare()
            player.playWhenReady = true
        }
    }
    LaunchedEffect(media.id) {
        if (resumeAt > 0) {
            resumeNotice = currentUi(UiR.string.resumed_from, MediaFormat.clock(resumeAt))
            delay(2600); resumeNotice = ""
        }
    }
    // Poll progress only while the phone overlay (or a drag) actually needs the numbers.
    LaunchedEffect(tv, controlsVisible, panel, seeking) {
        if (tv || !(controlsVisible || panel != PhonePanel.NONE || seeking)) return@LaunchedEffect
        while (true) {
            position = player.currentPosition.coerceAtLeast(0)
            duration = player.duration.coerceAtLeast(0)
            buffered = player.bufferedPosition.coerceAtLeast(0)
            delay(250)
        }
    }
    // Main controls auto-hide after ~3.2s while playing without any secondary overlay or drag.
    LaunchedEffect(controlsVisible, controlsActivity, feedbackSerial, playing, panel, captionExpanded, seeking, countdown, tv) {
        if (!tv && controlsVisible && playing && panel == PhonePanel.NONE && !captionExpanded && !seeking && countdown == 0) {
            delay(3200)
            controlsVisible = false
        }
    }
    LaunchedEffect(edgeNotice) { if (edgeNotice.isNotEmpty()) { delay(1600); edgeNotice = "" } }
    fun togglePlayback() {
        if (player.playWhenReady) player.pause() else {
            if (player.playbackState == Player.STATE_ENDED) player.seekTo(0)
            player.play()
        }
        controlsActivity++
    }
    // Buffering indicator appears only when a stall lasts longer than 250ms (start, quality switch, network).
    LaunchedEffect(buffering) {
        if (buffering) { delay(250); showBuffering = true } else showBuffering = false
    }
    // Screen stays on only while frames are actually playing.
    val hostView = LocalView.current
    DisposableEffect(hostView, playing) {
        hostView.keepScreenOn = playing
        onDispose { hostView.keepScreenOn = false }
    }
    val cancelCountdown: () -> Unit = {
        if (countdown > 0) countdown = 0
        latestRegister(null)
    }
    val countdownActive = countdown > 0
    LaunchedEffect(countdownActive) {
        if (!countdownActive) return@LaunchedEffect
        for (remaining in (PlaybackPolicy.AUTO_NEXT_COUNTDOWN_MS / 1000L).toInt() downTo 1) {
            countdown = remaining
            delay(1000)
        }
        latestNext?.invoke()
        countdown = 0
    }
    LaunchedEffect(countdownActive) {
        latestRegister(if (countdownActive) cancelCountdown else null)
    }
    DisposableEffect(Unit) { onDispose { latestRegister(null) } }
    LaunchedEffect(endBehavior, media.id) {
        if (media !is AnimatedGif) {
            player.repeatMode = if (PlaybackPolicy.loops(endBehavior, false)) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
        }
        if (endBehavior != EndBehavior.AUTO_NEXT) cancelCountdown()
    }
    LaunchedEffect(speed) {
        if (view?.boosting != true && kotlin.math.abs(player.playbackParameters.speed - speed) > 0.001f) {
            player.setPlaybackSpeed(speed)
        }
    }
    fun applySource(source: VideoVariant, value: Int, startAt: Long, keepPlaying: Boolean) {
        view?.finishBoost()
        player.setMediaItem(MediaItem.Builder().setUri(source.url).setMimeType(source.mimeType).build(), startAt)
        player.prepare()
        player.setPlaybackSpeed(latestSpeed)
        player.playWhenReady = keepPlaying
        quality = value
        error = ""
    }
    fun handleFailure(failure: PlaybackException) {
        val current = sourceFor(quality)
        // HLS failures fall back to the highest available MP4 variant before surfacing an error.
        val fallbackIndex = if (current == hls && hls != null && mp4.isNotEmpty()) mp4.lastIndex else -1
        if (fallbackIndex >= 0) {
            applySource(mp4[fallbackIndex], fallbackIndex, 0L, keepPlaying = true)
            feedback = currentUi(UiR.string.hls_fallback)
            feedbackSerial++
            return
        }
        error = failure.errorCodeName
    }
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    DisposableEffect(player, lifecycle) {
        val listener = object : Player.Listener {
            override fun onPlayerError(failure: PlaybackException) { handleFailure(failure) }
            override fun onPlaybackStateChanged(playbackState: Int) {
                buffering = playbackState == Player.STATE_BUFFERING
                if (playbackState == Player.STATE_ENDED && media !is AnimatedGif &&
                    latestBehavior == EndBehavior.AUTO_NEXT && latestNext != null && countdown == 0) {
                    countdown = (PlaybackPolicy.AUTO_NEXT_COUNTDOWN_MS / 1000L).toInt()
                }
            }
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                playing = isPlaying
                if (!isPlaying && player.playbackState == Player.STATE_READY && countdown > 0) cancelCountdown()
            }
            override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
                if (reason == Player.DISCONTINUITY_REASON_SEEK && countdown > 0) cancelCountdown()
            }
        }
        val analytics = object : AnalyticsListener {
            override fun onRenderedFirstFrame(eventTime: AnalyticsListener.EventTime, output: Any, renderTimeMs: Long) {
                if (BuildConfig.DEBUG) android.util.Log.d("XViewPlayback", "first_frame output=${output.javaClass.simpleName}")
            }
            override fun onVideoDecoderInitialized(eventTime: AnalyticsListener.EventTime, decoderName: String, initializedTimestampMs: Long, initializationDurationMs: Long) {
                if (BuildConfig.DEBUG) android.util.Log.d("XViewPlayback", "decoder=$decoderName")
            }
        }
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_PAUSE) { view?.finishBoost(); player.pause() }
        }
        player.addListener(listener); player.addAnalyticsListener(analytics); lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer); view?.finishBoost()
            val pausedAt = player.currentPosition
            val total = player.duration
            if (ResumePolicy.shouldRemember(pausedAt, total)) resume.put(resumeKey, pausedAt)
            view?.apply { this.seek = null; this.speed = null; this.changeSpeed = null; this.feedback = null; this.player = null }; view = null
            player.removeListener(listener); player.removeAnalyticsListener(analytics)
        }
    }
    fun changeQuality(source: VideoVariant, value: Int) {
        applySource(source, value, player.currentPosition, player.playWhenReady)
        // Remember a manual choice as the default quality for later videos and sessions.
        val remembered = when {
            value < 0 -> QualityPreference.AUTO
            value == mp4.lastIndex -> QualityPreference.HIGHEST
            value == 0 -> QualityPreference.DATA_SAVER
            else -> null
        }
        if (remembered != null && remembered != qualityPreference) onQualityPreference(remembered)
    }
    val surface: @Composable () -> Unit = {
        Box(Modifier.fillMaxSize().background(XViewColors.scrim)) {
            AndroidView(factory = { ctx ->
                val videoView = if (tv) android.view.LayoutInflater.from(ctx).inflate(R.layout.tv_video_surface, null, false) as GesturePlayerView
                    else GesturePlayerView(ctx)
                videoView.apply {
                // Native Media3 controls are disabled on every screen; the phone draws its own.
                useController = false
                if (tv) { isFocusable = false; descendantFocusability = android.view.ViewGroup.FOCUS_BLOCK_DESCENDANTS }
                this.player = player
                this.speed = { player.playbackParameters.speed }
                this.changeSpeed = { player.setPlaybackSpeed(it) }
                this.feedback = { boost = it }
                this.seek = { right ->
                    val seconds = if (right) forward else rewind
                    player.seekTo(PlaybackPolicy.seek(player.currentPosition, player.duration, seconds * (if (right) 1000L else -1000L)))
                    if (BuildConfig.DEBUG) android.util.Log.d("XViewPlayback", "seek offset=${if (right) seconds else -seconds} position=${player.currentPosition}")
                    feedback = currentUi(UiR.string.seek_feedback, if (right) "+" else "−", seconds); feedbackSerial++
                }
                // Blank tap: close the open secondary overlay first, otherwise toggle the main controls.
                this.onSurfaceTap = {
                    when {
                        panel != PhonePanel.NONE -> { panel = PhonePanel.NONE; controlsActivity++ }
                        captionExpanded -> { captionExpanded = false; controlsActivity++ }
                        !tv -> {
                            controlsVisible = !controlsVisible
                            if (!controlsVisible) { captionExpanded = false; panel = PhonePanel.NONE }
                            controlsActivity++
                        }
                    }
                }
                this.canSwipe = { !tv && panel == PhonePanel.NONE && !captionExpanded && !seeking }
                this.swipeHint = { direction -> swipeHint = direction ?: 0 }
                this.swipe = { direction ->
                    controlsActivity++
                    val target = if (direction > 0) io.github.tancan1998.xviewtv.core.domain.SwipeDirection.NEXT
                        else io.github.tancan1998.xviewtv.core.domain.SwipeDirection.PREVIOUS
                    when (PlaybackSwipePolicy.resolve(target, onNext != null, onPrevious != null)) {
                        SwipeOutcome.NEXT -> onNext?.invoke()
                        SwipeOutcome.PREVIOUS -> onPrevious?.invoke()
                        SwipeOutcome.AT_LAST -> edgeNotice = currentUi(UiR.string.queue_last)
                        SwipeOutcome.AT_FIRST -> edgeNotice = currentUi(UiR.string.queue_first)
                    }
                }
                view = this
            } }, modifier = Modifier.fillMaxSize(), update = { it.player = player },
                onRelease = { it.finishBoost(); it.player = null; it.onSurfaceTap = null; it.swipe = null; it.swipeHint = null; it.canSwipe = null; swipeHint = 0; if (view === it) view = null })
        }
    }
    val qualityOptions: @Composable () -> Unit = {
            Text(ui(UiR.string.quality), style = XViewTypography.hint, color = XViewColors.muted)
            hls?.let { source ->
                val label = if (quality == -1) ui(UiR.string.selected_option, ui(UiR.string.auto_quality)) else ui(UiR.string.auto_quality)
                if (tv) TvControl(label, click = { changeQuality(source, -1) })
                else OverlayChip(label, active = quality == -1) { changeQuality(source, -1) }
            }
            mp4.forEachIndexed { i, variant ->
                    val label = qualityLabel(ui, variant)
                    val option = if (quality == i) ui(UiR.string.selected_option, label) else label
                    if (tv) TvControl(option, click = { changeQuality(variant, i) })
                    else OverlayChip(label, active = quality == i) { changeQuality(variant, i) }
            }
    }
    val retryOrError: @Composable () -> Unit = {
        if (error.isNotEmpty()) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.background(XViewColors.scrim.copy(alpha = .78f), XViewShapes.medium).padding(horizontal = 12.dp, vertical = 8.dp)) {
            Text(ui(UiR.string.player_error, error), color = MaterialTheme.colorScheme.error, style = XViewTypography.hint)
            val retry: () -> Unit = {
                val source = sourceFor(quality)
                if (source != null) applySource(source, quality, player.currentPosition, keepPlaying = true)
            }
            if (tv) TvControl(ui(UiR.string.retry_playback), compact = true, click = retry)
            else OverlayChip(ui(UiR.string.retry_playback)) { retry() }
        }
    }
    if (tv) {
        Box(Modifier.fillMaxSize()) {
            TvPlayerSurface(player, tvTitle, rewind, forward, onBack, onPrevious, onNext, qualityOptions, surface,
                likeLabel = likeState?.let { likeSummary(it) }.orEmpty(), likeEnabled = !likePending && likeState != null,
                onToggleLike = onToggleLike,
                endBehavior = endBehavior, onEndBehavior = onEndBehavior,
                speed = speed, onSpeed = onSpeed,
                countdown = countdown, nextAuthor = nextPost?.author?.username,
                onPlayNow = { countdown = 0; latestRegister(null); latestNext?.invoke() }, onCancelCountdown = cancelCountdown,
                description = { if (post != null) PostCaption(post, translator, language, maxLines = 3) },
                buffering = showBuffering)
            if (error.isNotEmpty()) Column(Modifier.align(Alignment.BottomCenter).padding(16.dp)) { retryOrError() }
        }
        return
    }
    // Phone: full-screen video surface with fully self-drawn controls (native Media3 UI disabled).
    Box(Modifier.fillMaxSize().background(XViewColors.player)) {
        surface()
        val notice = boost?.let { ui(UiR.string.boost, String.format(java.util.Locale.ROOT, "%.1f", it)) } ?: feedback
        if (notice.isNotEmpty()) {
            Text(notice, modifier = Modifier.align(Alignment.TopCenter).padding(top = 76.dp)
                .background(XViewColors.scrim.copy(alpha = .8f), XViewShapes.medium).padding(horizontal = 16.dp, vertical = 10.dp),
                color = XViewColors.text, style = XViewTypography.sectionTitle)
        }
        if (resumeNotice.isNotEmpty()) {
            Text(resumeNotice, modifier = Modifier.align(Alignment.TopCenter).padding(top = 128.dp)
                .background(XViewColors.scrim.copy(alpha = .8f), XViewShapes.medium).padding(horizontal = 14.dp, vertical = 8.dp),
                color = XViewColors.success, style = XViewTypography.chip)
        }
        if (overlayVisible) {
            Box(Modifier.align(Alignment.TopCenter).fillMaxWidth().height(140.dp)
                .background(Brush.verticalGradient(listOf(XViewColors.scrim.copy(alpha = .88f), XViewColors.transparent))))
            Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(190.dp)
                .background(Brush.verticalGradient(listOf(XViewColors.transparent, XViewColors.scrim.copy(alpha = .9f)))))
            // Secondary overlay open: a transparent full-screen layer closes only that overlay on tap.
            if (panel != PhonePanel.NONE || captionExpanded) {
                Box(Modifier.fillMaxSize().pointerInput(Unit) {
                    detectTapGestures(onTap = {
                        panel = PhonePanel.NONE
                        captionExpanded = false
                        controlsActivity++
                    })
                })
            }
            // Top bar: back + author identity (weighted) + like + settings gear.
            Row(Modifier.align(Alignment.TopStart).fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OverlayChip("←") { onBack() }
                if (post != null) {
                    XButton(onClick = { onOpenAuthor?.invoke(); controlsActivity++ }, enabled = onOpenAuthor != null,
                        modifier = Modifier.weight(1f),
                        shape = ButtonDefaults.shape(shape = XViewShapes.pill),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                        colors = ButtonDefaults.colors(
                            containerColor = XViewColors.scrim.copy(alpha = .55f), contentColor = XViewColors.text,
                            disabledContainerColor = XViewColors.scrim.copy(alpha = .35f), disabledContentColor = XViewColors.muted,
                            focusedContainerColor = XViewColors.primary, focusedContentColor = XViewColors.background)) {
                        avatar(post.author.avatarUrl, Modifier.size(28.dp).clip(RoundedCornerShape(50)))
                        Spacer(Modifier.width(8.dp))
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(post.author.displayName, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                style = XViewTypography.authorName, color = XViewColors.text)
                            if (queueLabel.isNotEmpty()) Text(queueLabel, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                style = XViewTypography.meta, color = XViewColors.muted)
                        }
                    }
                } else Spacer(Modifier.weight(1f))
                likeState?.let { state ->
                    OverlayChip(likeSummary(state), active = state.liked, enabled = !likePending,
                        highlightColor = XViewColors.like) { controlsActivity++; onToggleLike?.invoke() }
                }
                OverlayChip("⚙", active = panel == PhonePanel.CONTROLS) {
                    panel = if (panel == PhonePanel.CONTROLS) PhonePanel.NONE else PhonePanel.CONTROLS
                    controlsActivity++
                }
            }
            if (captionExpanded && post != null) {
                PostCaption(post, translator, language, maxLines = 12,
                    modifier = Modifier.align(Alignment.TopStart).fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 64.dp)
                        .background(XViewColors.scrim.copy(alpha = .86f), XViewShapes.medium).padding(16.dp))
            }
            if (panel == PhonePanel.CONTROLS) {
                // Settings sheet: no fixed offsets for a native bar, just a safe bottom margin.
                Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 16.dp)
                    .background(XViewColors.scrim.copy(alpha = .9f), XViewShapes.medium).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(18.dp)) {
                    PanelGroup(ui(UiR.string.quality)) {
                        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            if (hls != null) OverlayChip(ui(UiR.string.auto_quality), active = quality == -1) { changeQuality(hls, -1) }
                            mp4.forEachIndexed { i, variant ->
                                OverlayChip(qualityLabel(ui, variant), active = quality == i) { changeQuality(variant, i) }
                            }
                        }
                    }
                    PanelGroup(ui(UiR.string.playback_speed_title)) {
                        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            PlaybackPolicy.speeds.forEach { value ->
                                OverlayChip(speedText(value), active = kotlin.math.abs(speed - value) < 0.001f) { onSpeed(value) }
                            }
                        }
                    }
                    PanelGroup(ui(UiR.string.end_behavior)) {
                        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            EndBehavior.entries.forEach { value ->
                                OverlayChip(endBehaviorLabel(ui, value), active = endBehavior == value) { onEndBehavior(value) }
                            }
                        }
                    }
                }
            } else if (controlsVisible) {
                // Center play/pause (buffering has its own overlay and never overlaps the button).
                if (!showBuffering && countdown == 0) {
                    Box(Modifier.align(Alignment.Center)) {
                        PlayPauseButton(playing = playing, onClick = { togglePlayback() })
                    }
                }
                // Bottom self-drawn progress bar + time + compact function buttons.
                val shownPosition = seekFraction?.let { (it * duration).toLong() } ?: position
                Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("${MediaFormat.clock(shownPosition)} / ${MediaFormat.clock(duration)}",
                            style = XViewTypography.meta, color = XViewColors.text)
                        Spacer(Modifier.weight(1f))
                        if (post != null) OverlayChip(ui(if (captionExpanded) UiR.string.caption_hide else UiR.string.caption_expand), active = captionExpanded) {
                            captionExpanded = !captionExpanded
                            panel = PhonePanel.NONE
                            controlsActivity++
                        }
                        if (onFlipOrientation != null) OverlayChip(ui(if (landscape) UiR.string.rotate_portrait else UiR.string.rotate_landscape)) {
                            onFlipOrientation(); controlsActivity++
                        }
                    }
                    PlayerProgressBar(player, position, duration, buffered, enabled = controlsVisible,
                        onSeekStart = { seeking = true; controlsActivity++ },
                        onPreview = { fraction -> seekFraction = fraction },
                        onSeekEnd = { seeking = false; controlsActivity++ })
                }
            }
        }
        // Vertical swipe hints: next fades in from the top, previous from the bottom.
        if (swipeHint != 0) {
            val hintText = ui(if (swipeHint > 0) UiR.string.swipe_next_hint else UiR.string.swipe_prev_hint)
            val hintModifier = if (swipeHint > 0) Modifier.align(Alignment.TopCenter).padding(top = 88.dp)
            else Modifier.align(Alignment.BottomCenter).padding(bottom = 170.dp)
            Text(hintText, modifier = hintModifier.background(XViewColors.scrim.copy(alpha = .78f), XViewShapes.pill)
                .padding(horizontal = 16.dp, vertical = 8.dp), color = XViewColors.text, style = XViewTypography.body)
        }
        if (edgeNotice.isNotEmpty()) {
            Text(edgeNotice, modifier = Modifier.align(Alignment.Center).background(XViewColors.scrim.copy(alpha = .8f), XViewShapes.pill)
                .padding(horizontal = 16.dp, vertical = 8.dp), color = XViewColors.text, style = XViewTypography.body)
        }
        if (showBuffering) BufferingOverlay(Modifier.align(Alignment.Center))
        if (countdown > 0 && nextPost != null) {
            CountdownCard(nextPost.author.username, countdown,
                onPlayNow = { countdown = 0; latestRegister(null); latestNext?.invoke() },
                onCancel = cancelCountdown, modifier = Modifier.align(Alignment.Center))
        }
        if (error.isNotEmpty()) Column(Modifier.align(Alignment.BottomCenter).padding(bottom = 24.dp)) { retryOrError() }
    }
}

/** Circular translucent self-drawn Play/Pause button shown in the middle of the phone surface. */
@Composable
private fun PlayPauseButton(playing: Boolean, onClick: () -> Unit) {
    val ui = rememberStrings()
    val label = ui(if (playing) UiR.string.pause_video else UiR.string.play_video)
    val iconColor = XViewColors.text
    XButton(onClick = onClick,
        modifier = Modifier.size(64.dp).semantics { contentDescription = label },
        shape = ButtonDefaults.shape(shape = XViewShapes.pill),
        contentPadding = PaddingValues(0.dp),
        colors = ButtonDefaults.colors(
            containerColor = XViewColors.scrim.copy(alpha = .55f), contentColor = iconColor,
            focusedContainerColor = XViewColors.primary, focusedContentColor = XViewColors.background)) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Canvas(Modifier.size(26.dp)) {
                if (playing) {
                    val barWidth = size.width * 0.22f
                    val corner = CornerRadius(2.dp.toPx(), 2.dp.toPx())
                    drawRoundRect(iconColor, Offset(size.width * 0.18f, size.height * 0.12f),
                        Size(barWidth, size.height * 0.76f), corner)
                    drawRoundRect(iconColor, Offset(size.width * 0.60f, size.height * 0.12f),
                        Size(barWidth, size.height * 0.76f), corner)
                } else {
                    val path = Path().apply {
                        moveTo(size.width * 0.22f, size.height * 0.12f)
                        lineTo(size.width * 0.88f, size.height * 0.5f)
                        lineTo(size.width * 0.22f, size.height * 0.88f)
                        close()
                    }
                    drawPath(path, iconColor)
                }
            }
        }
    }
}

/**
 * Self-drawn progress bar: total track, buffered track, played track and a thumb. Drag updates
 * only the local preview fraction; a single precise seek happens on release.
 */
@Composable
private fun PlayerProgressBar(player: Player, position: Long, duration: Long, buffered: Long,
    enabled: Boolean, onSeekStart: () -> Unit, onPreview: (Float?) -> Unit, onSeekEnd: () -> Unit,
    modifier: Modifier = Modifier) {
    var dragFraction by remember { mutableStateOf<Float?>(null) }
    var widthPx by remember { mutableIntStateOf(0) }
    val trackColor = XViewColors.outline
    val bufferColor = XViewColors.muted.copy(alpha = .55f)
    val playedColor = XViewColors.primary
    val thumbColor = XViewColors.text
    val fraction = dragFraction ?: if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f
    val bufferFraction = if (duration > 0) (buffered.toFloat() / duration).coerceIn(0f, 1f) else 0f
    Box(modifier.fillMaxWidth().height(28.dp)
        .onSizeChanged { widthPx = it.width }
        .pointerInput(duration, widthPx, enabled) {
            if (!enabled || duration <= 0 || widthPx <= 0) return@pointerInput
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                down.consume()
                var current = (down.position.x / widthPx).coerceIn(0f, 1f)
                dragFraction = current
                onPreview(current)
                onSeekStart()
                drag(down.id) { change ->
                    change.consume()
                    current = (change.position.x / widthPx).coerceIn(0f, 1f)
                    dragFraction = current
                    onPreview(current)
                }
                onPreview(null)
                onSeekEnd()
                dragFraction = null
                player.seekTo((current * duration).toLong())
            }
        }) {
        Canvas(Modifier.fillMaxSize()) {
            val centerY = size.height / 2f
            val trackHeight = 4.dp.toPx()
            val corner = CornerRadius(trackHeight / 2f, trackHeight / 2f)
            val top = centerY - trackHeight / 2f
            drawRoundRect(trackColor, Offset(0f, top), Size(size.width, trackHeight), corner)
            if (bufferFraction > 0f) {
                drawRoundRect(bufferColor, Offset(0f, top), Size(size.width * bufferFraction, trackHeight), corner)
            }
            if (fraction > 0f) {
                drawRoundRect(playedColor, Offset(0f, top), Size(size.width * fraction, trackHeight), corner)
            }
            drawCircle(thumbColor, radius = 7.dp.toPx(), center = Offset(size.width * fraction, centerY))
        }
    }
}

/** Translucent buffering card shown after a 250ms stall, on both phone and TV. */
@Composable
private fun BufferingOverlay(modifier: Modifier = Modifier) {
    val ui = rememberStrings()
    Row(modifier.background(XViewColors.scrim.copy(alpha = .72f), XViewShapes.medium).padding(horizontal = 18.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        LoadingIndicator(label = ui(UiR.string.buffering))
    }
}

/** One option group in the phone settings panel: its title hugs the chips 8dp above them. */
@Composable
private fun PanelGroup(title: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = XViewTypography.hint, color = XViewColors.muted)
        content()
    }
}

/** Countdown card shown when a video ended with AUTO_NEXT and a next item exists. */
@Composable
private fun CountdownCard(author: String, seconds: Int, onPlayNow: () -> Unit, onCancel: () -> Unit, modifier: Modifier = Modifier) {
    val ui = rememberStrings()
    val tv = isTelevision()
    Column(modifier.background(XViewColors.scrim.copy(alpha = .84f), XViewShapes.medium).padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(ui(UiR.string.auto_next_notice, seconds, author), color = XViewColors.text, style = XViewTypography.body)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (tv) TvControl(ui(UiR.string.play_now), compact = true, click = onPlayNow)
            else XButton(onClick = onPlayNow, shape = ButtonDefaults.shape(shape = XViewShapes.pill),
                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 9.dp)) {
                Text(ui(UiR.string.play_now), style = XViewTypography.chip)
            }
            if (tv) TvControl(ui(UiR.string.cancel), compact = true, click = onCancel)
            else XButton(onClick = onCancel, shape = ButtonDefaults.shape(shape = XViewShapes.pill),
                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 9.dp)) {
                Text(ui(UiR.string.cancel), style = XViewTypography.chip)
            }
        }
    }
}

/** Compact translucent pill used by the phone overlay; touch-capable and focus-visible on every screen. */
@Composable
private fun OverlayChip(label: String, active: Boolean = false, enabled: Boolean = true,
    highlightColor: Color = XViewColors.primary, onClick: () -> Unit) {
    XButton(onClick = onClick, enabled = enabled,
        modifier = Modifier.heightIn(min = 36.dp)
            .border(1.dp, if (active) highlightColor.copy(alpha = .6f) else XViewColors.outline, XViewShapes.pill),
        shape = ButtonDefaults.shape(shape = XViewShapes.pill),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
        colors = ButtonDefaults.colors(
            containerColor = XViewColors.scrim.copy(alpha = .55f),
            contentColor = if (active) highlightColor else XViewColors.text,
            disabledContainerColor = XViewColors.scrim.copy(alpha = .35f), disabledContentColor = XViewColors.muted,
            focusedContainerColor = XViewColors.primary, focusedContentColor = XViewColors.background)) {
        Text(label, style = XViewTypography.chip, maxLines = 1, softWrap = false)
    }
}

internal fun qualityLabel(ui: UiStrings, variant: VideoVariant): String {
    val resolution = Regex("/(\\d{2,4})x(\\d{2,4})/").find(variant.url)?.groupValues?.get(2)
    return resolution?.let { ui(UiR.string.quality_resolution, it) } ?: ui(UiR.string.quality_bitrate, (variant.bitrate ?: 0) / 1000)
}

internal fun endBehaviorLabel(ui: UiStrings, value: EndBehavior): String = ui(when (value) {
    EndBehavior.AUTO_NEXT -> UiR.string.end_behavior_auto
    EndBehavior.LOOP_ONE -> UiR.string.end_behavior_loop
    EndBehavior.STOP -> UiR.string.end_behavior_stop
})

private fun Context.findActivity(): Activity? {
    var current: Context? = this
    while (current is ContextWrapper) {
        if (current is Activity) return current
        current = current.baseContext
    }
    return null
}

/** Hide system bars while the phone player is open. */
private fun applyImmersive(window: android.view.Window, enabled: Boolean) {
    if (android.os.Build.VERSION.SDK_INT >= 30) {
        window.setDecorFitsSystemWindows(!enabled)
        val controller = window.insetsController
        if (enabled) {
            controller?.hide(android.view.WindowInsets.Type.systemBars())
            controller?.systemBarsBehavior = android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        } else {
            controller?.show(android.view.WindowInsets.Type.systemBars())
        }
    } else {
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = if (enabled) {
            android.view.View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or android.view.View.SYSTEM_UI_FLAG_FULLSCREEN or
                android.view.View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or android.view.View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                android.view.View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or android.view.View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        } else android.view.View.SYSTEM_UI_FLAG_VISIBLE
    }
}
