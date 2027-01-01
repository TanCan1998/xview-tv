package io.github.tancan1998.xviewtv

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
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
    val context = LocalContext.current.applicationContext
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
    // Near the end of the loaded queue: ask the host for the next page, new videos are appended live.
    LaunchedEffect(queue.size, safeIndex) {
        if (queue.isNotEmpty() && queue.lastIndex - safeIndex <= 2) onQueueLow()
    }
    var endBehavior by remember { mutableStateOf(preferences.endBehavior()) }
    var speed by remember { mutableFloatStateOf(preferences.playbackSpeed()) }
    val qualityPreference = remember { preferences.qualityPreference() }
    val entryKey = entry?.let { "${it.post.id}:${it.media.id}" }
    val cancelEnd = remember(entryKey) { mutableStateOf<(() -> Unit)?>(null) }
    // One connection pool per proxy configuration; switching videos reuses it instead of rebuilding TLS.
    val sharedClient = remember(config) {
        NetworkPolicy.client(config).newBuilder().readTimeout(25, java.util.concurrent.TimeUnit.SECONDS)
            .callTimeout(0, java.util.concurrent.TimeUnit.SECONDS).build()
    }
    DisposableEffect(sharedClient) { onDispose { NetworkPolicy.dispose(sharedClient) } }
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
        if (entry != null && attachment != null && attachment !is Photo) key(entry.post.id, attachment.id, config) {
            OpenSourcePlayer(attachment, sharedClient, preferences.seekBack(), preferences.seekForward(),
                resumeKey = "${entry.post.id}:${attachment.id}", resume = resume,
                speed = speed, onSpeed = changeSpeed, endBehavior = endBehavior, onEndBehavior = changeEndBehavior,
                qualityPreference = qualityPreference,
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
    val compact = LocalConfiguration.current.screenWidthDp < 600
    val short = LocalConfiguration.current.screenHeightDp < 480
    Column(Modifier.fillMaxSize().background(XViewColors.player).padding(if (compact || short) 8.dp else 20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically) {
            XButton(onClick = exit) { Text(ui(UiR.string.back_feed)) }
            XButton(onClick = { previous?.let { index = it } }, enabled = previous != null) { Text(ui(UiR.string.previous_video)) }
            XButton(onClick = { next?.let { index = it } }, enabled = next != null) { Text(ui(UiR.string.next_video)) }
            entry?.post?.let { current ->
                val likeState = LikePolicy.state(current, actions.likeStates)
                XButton(onClick = { actions.toggleLike(current) }, enabled = !actions.likePending.contains(current.id)) {
                    Text(likeSummary(likeState), color = if (likeState.liked) XViewColors.like else XViewColors.text)
                }
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            val current = entry
            if (current == null) Text(ui(UiR.string.media_unavailable))
            else when (val attachment = current.media) {
                is Photo -> Text(ui(UiR.string.media_unavailable))
                else -> key(current.post.id, attachment.id, config) {
                    OpenSourcePlayer(attachment, sharedClient, preferences.seekBack(), preferences.seekForward(),
                        resumeKey = "${current.post.id}:${attachment.id}", resume = resume,
                        speed = speed, onSpeed = changeSpeed, endBehavior = endBehavior, onEndBehavior = changeEndBehavior,
                        qualityPreference = qualityPreference,
                        onPrevious = previous?.let { { index = it } }, onNext = next?.let { { index = it } },
                        nextPost = next?.let { queue[it].post },
                        likeState = LikePolicy.state(current.post, actions.likeStates),
                        likePending = actions.likePending.contains(current.post.id),
                        onToggleLike = { actions.toggleLike(current.post) },
                        registerCancel = { cancelEnd.value = it },
                        caption = { Text(current.post.text.ifBlank { ui(UiR.string.view_media) }, maxLines = 3) })
                }
            }
        }
    }
}

/**
 * One foreground player for one media attachment. Native Media3 controls stay available for touch,
 * D-pad, speed, tracks and seek; every overlay action is a composable sibling of the surface.
 */
@androidx.annotation.OptIn(UnstableApi::class)
@Composable
private fun OpenSourcePlayer(
    media: MediaAttachment, client: OkHttpClient, rewind: Int, forward: Int,
    resumeKey: String, resume: ResumePositions,
    speed: Float, onSpeed: (Float) -> Unit,
    endBehavior: EndBehavior, onEndBehavior: (EndBehavior) -> Unit,
    qualityPreference: QualityPreference,
    tvTitle: String = "", onBack: () -> Unit = {}, onPrevious: (() -> Unit)? = null, onNext: (() -> Unit)? = null,
    nextPost: Post? = null,
    likeState: LikeState? = null, likePending: Boolean = false, onToggleLike: (() -> Unit)? = null,
    registerCancel: ((() -> Unit)?) -> Unit = {},
    caption: @Composable () -> Unit = {},
) {
    val ui = rememberStrings()
    val context = LocalContext.current.applicationContext
    val tv = isTelevision()
    val short = LocalConfiguration.current.screenHeightDp < 480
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
    val player = remember(media.id, client) {
        // Codec capability filtering remains with Media3; stable sorting keeps platform order within each group.
        val selector = MediaCodecSelector { mime, secure, tunneling ->
            MediaCodecUtil.getDecoderInfos(mime, secure, tunneling).sortedByDescending { it.hardwareAccelerated }
        }
        val renderers = DefaultRenderersFactory(context).setMediaCodecSelector(selector)
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_OFF).setEnableDecoderFallback(true)
        ExoPlayer.Builder(context, renderers)
            .setSeekBackIncrementMs(rewind * 1000L).setSeekForwardIncrementMs(forward * 1000L)
            .setLoadControl(DefaultLoadControl.Builder().setBufferDurationsMs(5000, 15000, 750, 1500)
                .setTargetBufferBytes(16 * 1024 * 1024).setPrioritizeTimeOverSizeThresholds(false).build())
            .setMediaSourceFactory(DefaultMediaSourceFactory(OkHttpDataSource.Factory(client)))
            .build().apply {
                if (BuildConfig.DEBUG) PlayerDiagnostics.active.incrementAndGet()
                val source = sourceFor(initialQuality)
                if (source != null && WebTimelineParser.safeUrl(source.url) != null) {
                    setMediaItem(MediaItem.Builder().setUri(source.url).setMimeType(source.mimeType).build(), resumeAt)
                    setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
                    repeatMode = if (PlaybackPolicy.loops(endBehavior, media is AnimatedGif)) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
                    setPlaybackSpeed(PlaybackPolicy.speed(speed))
                    prepare(); playWhenReady = true
                }
            }
    }
    var error by remember { mutableStateOf("") }
    var decoder by remember { mutableStateOf("") }
    var position by remember { mutableLongStateOf(0) }
    var duration by remember { mutableLongStateOf(0) }
    var buffered by remember { mutableLongStateOf(0) }
    var boost by remember { mutableStateOf<Float?>(null) }
    var feedback by remember { mutableStateOf("") }
    var feedbackSerial by remember { mutableIntStateOf(0) }
    var view by remember { mutableStateOf<GesturePlayerView?>(null) }
    var playing by remember { mutableStateOf(true) }
    var countdown by remember { mutableIntStateOf(0) }
    var resumeNotice by remember { mutableStateOf("") }
    val currentUi by rememberUpdatedState(ui)
    val latestNext by rememberUpdatedState(onNext)
    val latestBehavior by rememberUpdatedState(endBehavior)
    val latestRegister by rememberUpdatedState(registerCancel)
    val latestSpeed by rememberUpdatedState(speed)
    val latestPosition by rememberUpdatedState(position)
    val latestDuration by rememberUpdatedState(duration)
    LaunchedEffect(feedbackSerial) { if (feedback.isNotEmpty()) { delay(900); feedback = "" } }
    LaunchedEffect(player) {
        while (true) {
            position = player.currentPosition
            duration = player.duration.coerceAtLeast(0)
            buffered = player.bufferedPosition.coerceAtLeast(0)
            delay(500)
        }
    }
    LaunchedEffect(media.id) {
        if (resumeAt > 0) {
            resumeNotice = currentUi(UiR.string.resumed_from, formatTime(resumeAt))
            delay(2600); resumeNotice = ""
        }
    }
    // Screen stays on only while frames are actually playing.
    val hostView = LocalView.current
    DisposableEffect(hostView, playing) {
        hostView.keepScreenOn = playing
        onDispose { hostView.keepScreenOn = false }
    }
    // Leaving a video in the middle remembers its progress for this account session.
    DisposableEffect(media.id, resumeKey) {
        onDispose {
            if (ResumePolicy.shouldRemember(latestPosition, latestDuration)) resume.put(resumeKey, latestPosition)
        }
    }
    val cancelCountdown: () -> Unit = {
        if (countdown > 0) { countdown = 0 }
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
                decoder = decoderName
                if (BuildConfig.DEBUG) android.util.Log.d("XViewPlayback", "decoder=$decoderName")
            }
        }
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_PAUSE) { view?.finishBoost(); player.pause() }
        }
        player.addListener(listener); player.addAnalyticsListener(analytics); lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer); view?.finishBoost()
            view?.apply { seek = null; speed = null; changeSpeed = null; this.feedback = null; this.player = null }; view = null
            player.removeListener(listener); player.removeAnalyticsListener(analytics)
            player.stop(); player.clearMediaItems(); player.release()
            if (BuildConfig.DEBUG) PlayerDiagnostics.active.decrementAndGet()
        }
    }
    fun changeQuality(source: VideoVariant, value: Int) {
        applySource(source, value, player.currentPosition, player.playWhenReady)
    }
    val surface: @Composable () -> Unit = {
        Box(Modifier.fillMaxSize().background(XViewColors.scrim)) {
            AndroidView(factory = { ctx ->
                val videoView = if (tv) android.view.LayoutInflater.from(ctx).inflate(R.layout.tv_video_surface, null, false) as GesturePlayerView
                    else GesturePlayerView(ctx)
                videoView.apply {
                useController = !tv; controllerShowTimeoutMs = 2500; controllerAutoShow = !tv
                if (tv) { isFocusable = false; descendantFocusability = android.view.ViewGroup.FOCUS_BLOCK_DESCENDANTS }
                setShowBuffering(androidx.media3.ui.PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
                setShowFastForwardButton(true); setShowRewindButton(true); setShowNextButton(false); setShowPreviousButton(false)
                this.player = player
                speed = { player.playbackParameters.speed }; changeSpeed = { player.setPlaybackSpeed(it) }
                this.feedback = { boost = it }
                seek = { right ->
                    val seconds = if (right) forward else rewind
                    player.seekTo(PlaybackPolicy.seek(player.currentPosition, player.duration, seconds * (if (right) 1000L else -1000L)))
                    if (BuildConfig.DEBUG) android.util.Log.d("XViewPlayback", "seek offset=${if (right) seconds else -seconds} position=${player.currentPosition}")
                    feedback = currentUi(UiR.string.seek_feedback, if (right) "+" else "−", seconds); feedbackSerial++
                }
                view = this; if (!tv) showController()
            } }, modifier = Modifier.fillMaxSize(), update = { it.player = player },
                onRelease = { it.finishBoost(); it.player = null; if (view === it) view = null })
            val notice = boost?.let { ui(UiR.string.boost, String.format(java.util.Locale.ROOT, "%.1f", it)) } ?: feedback
            if (notice.isNotEmpty()) Text(notice, Modifier.align(Alignment.TopCenter).padding(20.dp).background(XViewColors.scrim.copy(alpha = .75f)).padding(12.dp), color = XViewColors.text)
            if (resumeNotice.isNotEmpty()) Text(resumeNotice, Modifier.align(Alignment.TopCenter).padding(top = 72.dp).background(XViewColors.scrim.copy(alpha = .75f)).padding(10.dp),
                style = MaterialTheme.typography.labelMedium, color = XViewColors.success)
            if (countdown > 0 && nextPost != null) CountdownCard(nextPost.author.username, countdown,
                onPlayNow = { countdown = 0; latestRegister(null); latestNext?.invoke() },
                onCancel = cancelCountdown, modifier = Modifier.align(Alignment.Center))
        }
    }
    val qualityOptions: @Composable () -> Unit = {
            Text(ui(UiR.string.quality), style = MaterialTheme.typography.labelMedium)
            hls?.let { source ->
                val label = if (quality == -1) ui(UiR.string.selected_option, ui(UiR.string.auto_quality)) else ui(UiR.string.auto_quality)
                if (tv) TvControl(label, click = { changeQuality(source, -1) })
                else XButton(onClick = { changeQuality(source, -1) }) { Text(label) }
            }
            mp4.forEachIndexed { i, variant ->
                    val resolution = Regex("/(\\d{2,4})x(\\d{2,4})/").find(variant.url)?.groupValues?.get(2)
                    val label = resolution?.let { ui(UiR.string.quality_resolution, it) } ?: ui(UiR.string.quality_bitrate, (variant.bitrate ?: 0) / 1000)
                    val option = if (quality == i) ui(UiR.string.selected_option, label) else label
                    if (tv) TvControl(option, click = { changeQuality(variant, i) })
                    else XButton(onClick = { changeQuality(variant, i) }) { Text(option) }
            }
    }
    val retryOrError: @Composable () -> Unit = {
        if (error.isNotEmpty()) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(ui(UiR.string.player_error, error), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelSmall)
            if (tv) TvControl(ui(UiR.string.retry_playback), compact = true, click = {
                sourceFor(quality)?.let { applySource(it, quality, position, keepPlaying = true) }
            })
            else XButton(onClick = {
                sourceFor(quality)?.let { applySource(it, quality, position, keepPlaying = true) }
            }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)) { Text(ui(UiR.string.retry_playback)) }
        }
    }
    if (tv) {
        Box(Modifier.fillMaxSize()) {
            TvPlayerSurface(player, tvTitle, position, duration, rewind, forward, onBack, onPrevious, onNext, qualityOptions, surface,
                buffered = buffered,
                likeLabel = likeState?.let { likeSummary(it) }.orEmpty(), likeEnabled = !likePending && likeState != null,
                onToggleLike = onToggleLike,
                endBehavior = endBehavior, onEndBehavior = onEndBehavior,
                countdown = countdown, nextAuthor = nextPost?.author?.username,
                onPlayNow = { countdown = 0; latestRegister(null); latestNext?.invoke() }, onCancelCountdown = cancelCountdown)
            Column(Modifier.align(Alignment.BottomCenter).padding(16.dp)) { retryOrError() }
        }
        return
    }
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.weight(1f).fillMaxWidth()) { surface() }
        Column(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp)) { caption() }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            qualityOptions()
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            EndBehaviorRow(endBehavior, onEndBehavior)
            SpeedRow(speed, onSpeed)
        }
        Text(ui(UiR.string.playback_status, formatTime(position), formatTime(duration)), style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = 8.dp))
        if (!short) Text(ui(UiR.string.hold_hint), style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(horizontal = 8.dp))
        if (BuildConfig.DEBUG && !short) Text(if (decoder.isBlank()) ui(UiR.string.decoder_wait) else ui(UiR.string.decoder, decoder), style = MaterialTheme.typography.labelSmall)
        Box(Modifier.padding(horizontal = 8.dp)) { retryOrError() }
    }
}

/** Countdown card shown when a video ended with AUTO_NEXT and a next item exists. */
@Composable
private fun CountdownCard(author: String, seconds: Int, onPlayNow: () -> Unit, onCancel: () -> Unit, modifier: Modifier = Modifier) {
    val ui = rememberStrings()
    val tv = isTelevision()
    Column(modifier.background(XViewColors.scrim.copy(alpha = .84f), XViewShapes.medium).padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(ui(UiR.string.auto_next_notice, seconds, author), color = XViewColors.text, style = MaterialTheme.typography.labelMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (tv) TvControl(ui(UiR.string.play_now), compact = true, click = onPlayNow)
            else XButton(onClick = onPlayNow) { Text(ui(UiR.string.play_now)) }
            if (tv) TvControl(ui(UiR.string.cancel), compact = true, click = onCancel)
            else XButton(onClick = onCancel) { Text(ui(UiR.string.cancel)) }
        }
    }
}

@Composable
private fun EndBehaviorRow(current: EndBehavior, onSelect: (EndBehavior) -> Unit) {
    val ui = rememberStrings()
    val tv = isTelevision()
    EndBehavior.entries.forEach { value ->
        val label = ui(when (value) {
            EndBehavior.AUTO_NEXT -> UiR.string.end_behavior_auto
            EndBehavior.LOOP_ONE -> UiR.string.end_behavior_loop
            EndBehavior.STOP -> UiR.string.end_behavior_stop
        })
        if (tv) TvControl(label, compact = true, click = { onSelect(value) })
        else XButton(onClick = { onSelect(value) }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
            colors = ButtonDefaults.colors(
                containerColor = if (current == value) XViewColors.primary.copy(alpha = .22f) else Panel,
                contentColor = if (current == value) XViewColors.primary else Muted,
                focusedContainerColor = XViewColors.primary, focusedContentColor = XViewColors.background)) { Text(label) }
    }
}

@Composable
private fun SpeedRow(current: Float, onSelect: (Float) -> Unit) {
    val tv = isTelevision()
    PlaybackPolicy.speeds.forEach { value ->
        if (tv) TvControl(speedText(value), compact = true, click = { onSelect(value) })
        else XButton(onClick = { onSelect(value) }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
            colors = ButtonDefaults.colors(
                containerColor = if (current == value) XViewColors.primary.copy(alpha = .22f) else Panel,
                contentColor = if (current == value) XViewColors.primary else Muted,
                focusedContainerColor = XViewColors.primary, focusedContentColor = XViewColors.background)) { Text(speedText(value)) }
    }
}

private fun formatTime(value: Long): String = "%d:%02d".format(java.util.Locale.ROOT, value / 60000, value / 1000 % 60)
