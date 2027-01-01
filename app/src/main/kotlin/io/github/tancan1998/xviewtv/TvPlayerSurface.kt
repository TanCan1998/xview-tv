package io.github.tancan1998.xviewtv

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.dp
import androidx.media3.common.Player
import androidx.tv.material3.*
import io.github.tancan1998.xviewtv.core.designsystem.*
import io.github.tancan1998.xviewtv.core.designsystem.R as UiR
import io.github.tancan1998.xviewtv.core.domain.EndBehavior
import io.github.tancan1998.xviewtv.core.domain.MediaFormat
import io.github.tancan1998.xviewtv.core.domain.PlaybackPolicy
import io.github.tancan1998.xviewtv.core.domain.TvPlaybackInputPolicy
import kotlinx.coroutines.delay

/**
 * One focus owner and one inactivity timer for every TV playback control. The compact toolbar floats
 * over the video, hides with the controls and wakes again as soon as focus enters the top row.
 * Progress polling only runs while the overlay is visible, so hidden playback never recomposes.
 */
@Composable
internal fun TvPlayerSurface(player: Player, title: String,
    rewind: Int, forward: Int, back: () -> Unit, previous: (() -> Unit)?, next: (() -> Unit)?,
    qualities: @Composable () -> Unit, surface: @Composable () -> Unit,
    likeLabel: String = "", likeEnabled: Boolean = false, onToggleLike: (() -> Unit)? = null,
    endBehavior: EndBehavior = EndBehavior.AUTO_NEXT, onEndBehavior: (EndBehavior) -> Unit = {},
    speed: Float = 1f, onSpeed: (Float) -> Unit = {},
    countdown: Int = 0, nextAuthor: String? = null, onPlayNow: (() -> Unit)? = null, onCancelCountdown: (() -> Unit)? = null,
    description: @Composable () -> Unit = {},
    buffering: Boolean = false) {
    val ui = rememberStrings()
    val focusManager = LocalFocusManager.current
    var visible by remember { mutableStateOf(false) }
    var videoFocused by remember { mutableStateOf(false) }
    var toolbarFocused by remember { mutableStateOf(false) }
    var activity by remember { mutableIntStateOf(0) }
    var stateNotice by remember { mutableStateOf("") }
    var noticeSerial by remember { mutableIntStateOf(0) }
    var lastSeekAt by remember { mutableLongStateOf(0) }
    var seekTarget by remember { mutableStateOf<Long?>(null) }
    var seekOffset by remember { mutableIntStateOf(0) }
    var seekSerial by remember { mutableIntStateOf(0) }
    var playing by remember { mutableStateOf(player.playWhenReady) }
    // Progress state is only polled while the control overlay is visible.
    var position by remember { mutableLongStateOf(0) }
    var duration by remember { mutableLongStateOf(0) }
    var buffered by remember { mutableLongStateOf(0) }
    val progressFocus = remember { FocusRequester() }
    val externalFocus = remember { FocusRequester() }
    val hiddenFocus = remember { FocusRequester() }
    var progressFocused by remember { mutableStateOf(false) }
    val controlKeys = remember { setOf(Key.DirectionUp, Key.DirectionDown, Key.DirectionLeft, Key.DirectionRight,
        Key.DirectionCenter, Key.Enter, Key.NumPadEnter) }
    var wakeKey by remember { mutableStateOf<Key?>(null) }
    fun hide() { visible = false; toolbarFocused = false }
    fun notePlayback() {
        stateNotice = ui(if (player.playWhenReady) UiR.string.play_video else UiR.string.pause_video)
        noticeSerial++
    }
    fun togglePlayback() {
        if (player.playWhenReady) player.pause() else {
            if (player.playbackState == Player.STATE_ENDED) player.seekTo(0)
            player.play()
        }
        notePlayback()
    }
    fun seekBy(deltaSeconds: Int, now: Long) {
        val target = PlaybackPolicy.seek(player.currentPosition, player.duration, deltaSeconds * 1000L)
        if (deltaSeconds < 0) player.seekBack() else player.seekForward()
        lastSeekAt = now
        seekTarget = target
        seekOffset = deltaSeconds
        seekSerial++
        stateNotice = ui(UiR.string.seek_feedback, if (deltaSeconds < 0) "−" else "+", kotlin.math.abs(deltaSeconds))
        noticeSerial++
    }
    LaunchedEffect(noticeSerial) { if (stateNotice.isNotEmpty()) { delay(1200); stateNotice = "" } }
    LaunchedEffect(seekSerial) { if (seekTarget != null) { delay(1100); seekTarget = null } }
    LaunchedEffect(player, visible) {
        if (!visible) return@LaunchedEffect
        while (true) {
            position = player.currentPosition
            duration = player.duration.coerceAtLeast(0)
            buffered = player.bufferedPosition.coerceAtLeast(0)
            delay(500)
        }
    }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onPlayWhenReadyChanged(value: Boolean, reason: Int) { playing = value }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }
    LaunchedEffect(visible) {
        if (visible) progressFocus.requestFocus() else if (videoFocused || toolbarFocused) hiddenFocus.requestFocus()
    }
    LaunchedEffect(Unit) { hiddenFocus.requestFocus() }
    LaunchedEffect(visible, activity, toolbarFocused) {
        if (visible && !toolbarFocused) { delay(TvPlaybackInputPolicy.CONTROLS_TIMEOUT_MS); hide() }
    }
    LaunchedEffect(countdown) { if (countdown > 0) { visible = true; activity++ } }
    BackHandler {
        if (countdown > 0 && onCancelCountdown != null) onCancelCountdown()
        else if (visible) hide()
        else back()
    }
    Column(Modifier.fillMaxSize().background(XViewColors.player)) {
        Box(Modifier.weight(1f).fillMaxWidth().background(XViewColors.player)
            .onFocusChanged { videoFocused = it.hasFocus }.focusGroup().onPreviewKeyEvent { event ->
            val code = event.nativeKeyEvent.keyCode
            val seekable = TvPlaybackInputPolicy.shouldSeek(event.nativeKeyEvent.repeatCount, android.os.SystemClock.uptimeMillis(), lastSeekAt)
            val mediaKey = when (code) {
                android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                    if (event.type == KeyEventType.KeyDown && TvPlaybackInputPolicy.shouldToggle(event.nativeKeyEvent.repeatCount)) togglePlayback()
                    true
                }
                android.view.KeyEvent.KEYCODE_MEDIA_PLAY -> {
                    if (event.type == KeyEventType.KeyDown) { player.play(); notePlayback() }
                    true
                }
                android.view.KeyEvent.KEYCODE_MEDIA_PAUSE -> {
                    if (event.type == KeyEventType.KeyDown) { player.pause(); notePlayback() }
                    true
                }
                android.view.KeyEvent.KEYCODE_MEDIA_NEXT -> {
                    if (event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0) next?.invoke()
                    true
                }
                android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS -> {
                    if (event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0) previous?.invoke()
                    true
                }
                android.view.KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
                    if (event.type == KeyEventType.KeyDown && seekable) seekBy(forward, android.os.SystemClock.uptimeMillis())
                    true
                }
                android.view.KeyEvent.KEYCODE_MEDIA_REWIND -> {
                    if (event.type == KeyEventType.KeyDown && seekable) seekBy(-rewind, android.os.SystemClock.uptimeMillis())
                    true
                }
                else -> false
            }
            if (mediaKey) return@onPreviewKeyEvent true
            if (event.key == wakeKey) {
                if (event.type == KeyEventType.KeyUp) wakeKey = null
                true
            } else if (event.key in controlKeys) {
                activity++
                if (!visible) {
                    if (event.type == KeyEventType.KeyDown) {
                        when (event.key) {
                            Key.DirectionLeft -> if (seekable) seekBy(-rewind, android.os.SystemClock.uptimeMillis())
                            Key.DirectionRight -> if (seekable) seekBy(forward, android.os.SystemClock.uptimeMillis())
                            Key.DirectionCenter, Key.Enter, Key.NumPadEnter ->
                                if (TvPlaybackInputPolicy.shouldToggle(event.nativeKeyEvent.repeatCount)) togglePlayback()
                            else -> { wakeKey = event.key; visible = true }
                        }
                    }
                    true
                } else false
            } else false
        }.onKeyEvent { event ->
            if (event.key in controlKeys) {
                if (event.type == KeyEventType.KeyDown) when (event.key) {
                    Key.DirectionUp -> if (!focusManager.moveFocus(FocusDirection.Up)) externalFocus.requestFocus()
                    Key.DirectionDown -> focusManager.moveFocus(FocusDirection.Down)
                    Key.DirectionLeft -> focusManager.moveFocus(FocusDirection.Left)
                    Key.DirectionRight -> focusManager.moveFocus(FocusDirection.Right)
                    else -> Unit
                }
                true
            } else false
        }) {
            surface()
            if (visible || toolbarFocused) {
                Row(Modifier.align(Alignment.TopCenter).fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)
                    .background(XViewColors.scrim.copy(alpha = .6f), RoundedCornerShape(12.dp)).focusGroup()
                    .onFocusChanged { toolbarFocused = it.hasFocus },
                    horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    TvControl(ui(UiR.string.back_feed), Modifier.focusRequester(externalFocus), compact = true, click = back)
                    TvControl(ui(UiR.string.previous_video), enabled = previous != null, compact = true, click = { previous?.invoke() })
                    TvControl(ui(UiR.string.next_video), enabled = next != null, compact = true, click = { next?.invoke() })
                    if (likeLabel.isNotEmpty() && onToggleLike != null) {
                        TvControl(likeLabel, enabled = likeEnabled, compact = true, click = onToggleLike)
                    }
                    TvControl(endBehaviorLabel(ui, endBehavior), compact = true, click = {
                        val values = EndBehavior.entries
                        onEndBehavior(values[(values.indexOf(endBehavior) + 1) % values.size])
                    })
                }
            }
            if (visible) {
                Column(Modifier.fillMaxSize().padding(top = 56.dp)
                    .background(Brush.verticalGradient(listOf(XViewColors.scrim.copy(alpha = .82f),
                        XViewColors.scrim.copy(alpha = .45f), XViewColors.scrim.copy(alpha = .88f))))
                    .padding(horizontal = 28.dp, vertical = 16.dp).focusGroup(),
                    verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    // Title/queue label sits 10dp above the post description block.
                    Column(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(title, style = XViewTypography.meta, color = XViewColors.textSecondary)
                        description()
                    }
                    if (countdown > 0 && nextAuthor != null) {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(ui(UiR.string.auto_next_notice, countdown, nextAuthor), color = XViewColors.text, style = XViewTypography.body)
                            onPlayNow?.let { play -> TvControl(ui(UiR.string.play_now), compact = true, click = play) }
                            onCancelCountdown?.let { cancel -> TvControl(ui(UiR.string.cancel), compact = true, click = cancel) }
                        }
                    }
                    Text(ui(if (playing) UiR.string.play_video else UiR.string.pause_video), color = XViewColors.primary, style = XViewTypography.chip)
                    val preview = seekTarget
                    if (preview != null) {
                        Text(ui(UiR.string.tv_seek_preview, signedSeconds(seekOffset), tvTime(preview)),
                            color = XViewColors.success, style = XViewTypography.meta)
                    }
                    XButton(onClick = { togglePlayback() },
                        modifier = Modifier.fillMaxWidth().focusRequester(progressFocus)
                            .onFocusChanged { progressFocused = it.isFocused }
                            .border(if (progressFocused) 3.dp else 1.dp, if (progressFocused) XViewColors.primary else XViewColors.outline, RoundedCornerShape(12.dp))
                            .onPreviewKeyEvent { event ->
                                if (event.key == Key.DirectionLeft || event.key == Key.DirectionRight) {
                                    if (event.type == KeyEventType.KeyDown) {
                                        val now = android.os.SystemClock.uptimeMillis()
                                        if (TvPlaybackInputPolicy.shouldSeek(event.nativeKeyEvent.repeatCount, now, lastSeekAt)) {
                                            seekBy(if (event.key == Key.DirectionLeft) -rewind else forward, now)
                                        }
                                    }
                                    true
                                } else false
                            },
                        colors = ButtonDefaults.colors(containerColor = XViewColors.surface, contentColor = XViewColors.text,
                            focusedContainerColor = XViewColors.surface, focusedContentColor = XViewColors.text),
                        scale = ButtonDefaults.scale(focusedScale = 1f)) {
                        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(ui(UiR.string.playback_status, tvTime(preview ?: position), tvTime(duration)),
                                style = XViewTypography.meta, color = XViewColors.text)
                            Box(Modifier.fillMaxWidth().height(6.dp).background(XViewColors.outline, RoundedCornerShape(3.dp))) {
                                if (duration > 0 && buffered > 0) {
                                    Box(Modifier.fillMaxWidth((buffered.toFloat() / duration).coerceIn(0f, 1f))
                                        .fillMaxHeight().background(XViewColors.muted.copy(alpha = .55f)))
                                }
                                val shown = if (duration > 0) ((preview ?: position).toFloat() / duration).coerceIn(0f, 1f) else 0f
                                Box(Modifier.fillMaxWidth(shown).fillMaxHeight()
                                    .background(if (preview != null) XViewColors.success else XViewColors.text))
                            }
                        }
                    }
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        PlaybackPolicy.speeds.forEach { value ->
                            TvControl(speedText(value), compact = true, click = { onSpeed(value) })
                        }
                        qualities()
                    }
                }
            }
            if (buffering) {
                Row(Modifier.align(Alignment.Center).background(XViewColors.scrim.copy(alpha = .72f), RoundedCornerShape(12.dp))
                    .padding(horizontal = 18.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    LoadingIndicator(label = ui(UiR.string.buffering))
                }
            }
            // Keep the hidden focus target tiny: no full-frame GPU layer over the SurfaceView.
            if (!visible) Box(Modifier.size(1.dp).focusRequester(hiddenFocus).focusable())
            val hiddenNotice = when {
                countdown > 0 && nextAuthor != null -> ui(UiR.string.auto_next_notice, countdown, nextAuthor)
                stateNotice.isNotEmpty() -> stateNotice
                !playing -> ui(UiR.string.pause_video)
                else -> ""
            }
            if (!visible && !buffering && hiddenNotice.isNotEmpty()) Text(
                hiddenNotice,
                Modifier.align(Alignment.Center).background(XViewColors.scrim.copy(alpha = .7f), RoundedCornerShape(12.dp)).padding(18.dp),
                color = XViewColors.primary, style = XViewTypography.sectionTitle)
        }
    }
}

@Composable
internal fun TvControl(label: String, modifier: Modifier = Modifier, enabled: Boolean = true, compact: Boolean = false,
    click: () -> Unit, detail: (@Composable () -> Unit)? = null) {
    var focused by remember { mutableStateOf(false) }
    XButton(onClick = click, enabled = enabled,
        modifier = modifier.then(if (compact) Modifier.height(32.dp) else Modifier).onFocusChanged { focused = it.isFocused }
            .border(if (focused) 3.dp else 1.dp, if (focused) XViewColors.primary else XViewColors.outline, RoundedCornerShape(12.dp)),
        contentPadding = PaddingValues(horizontal = if (compact) 12.dp else 16.dp, vertical = if (compact) 3.dp else 10.dp),
        colors = ButtonDefaults.colors(containerColor = XViewColors.surface, contentColor = XViewColors.text,
            focusedContainerColor = XViewColors.primary, focusedContentColor = XViewColors.background),
        scale = ButtonDefaults.scale(focusedScale = 1.04f)) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(label, style = XViewTypography.chip, maxLines = 1)
            detail?.invoke()
        }
    }
}

private fun signedSeconds(value: Int): String = if (value < 0) "−${-value}s" else "+${value}s"

private fun tvTime(value: Long): String = MediaFormat.clock(value)
