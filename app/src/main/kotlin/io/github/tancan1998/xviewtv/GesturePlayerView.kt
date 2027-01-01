package io.github.tancan1998.xviewtv

import android.content.Context
import android.view.GestureDetector
import android.view.MotionEvent
import androidx.media3.ui.PlayerView
import androidx.media3.common.util.UnstableApi
import io.github.tancan1998.xviewtv.core.domain.PlaybackBoost
import io.github.tancan1998.xviewtv.core.domain.PlaybackSwipePolicy
import io.github.tancan1998.xviewtv.core.domain.SwipeDirection

/**
 * Detect gestures only on the white video surface; native transport/time-bar children keep their
 * events. Double tap seek (outer 40%), right-side hold boost and vertical swipe-to-switch share one
 * tracker: swipes require a vertical-dominant move and never fire while a boost or double tap owns
 * the gesture.
 */
@androidx.annotation.OptIn(UnstableApi::class)
internal class GesturePlayerView(context: Context, attrs: android.util.AttributeSet? = null) : PlayerView(context, attrs) {
    var seek: ((Boolean) -> Unit)? = null
    var speed: (() -> Float)? = null
    var changeSpeed: ((Float) -> Unit)? = null
    var feedback: ((Float?) -> Unit)? = null
    /** Single tap on a blank surface area (used to close secondary overlays or toggle controls). */
    var onSurfaceTap: (() -> Unit)? = null
    /** Vertical swipe finished: +1 next video, -1 previous video. */
    var swipe: ((Int) -> Unit)? = null
    /** Live swipe hint while the finger is down: direction or null to clear. */
    var swipeHint: ((Int?) -> Unit)? = null
    /** Swipe gating (secondary panel open, caption expanded, progress reset dragging). */
    var canSwipe: (() -> Boolean)? = null
    private val boost = PlaybackBoost()
    private var tracking = false
    private var doubleTap = false
    private var longPressed = false
    private var downX = 0f
    private var downY = 0f
    private var downTime = 0L
    private var activeHint: Int? = null
    private val density: Float get() = resources.displayMetrics.density
    private val detector = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true
        override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
            onSurfaceTap?.invoke()
            return true
        }
        override fun onDoubleTap(e: MotionEvent): Boolean {
            doubleTap = true
            if (e.x < width * .4f || e.x > width * .6f) seek?.invoke(e.x > width / 2f)
            return true
        }
        override fun onLongPress(e: MotionEvent) {
            if (e.x > width * .6f && !doubleTap) {
                longPressed = true
                val accelerated = boost.begin(speed?.invoke() ?: 1f)
                changeSpeed?.invoke(accelerated); feedback?.invoke(accelerated)
                if (BuildConfig.DEBUG) android.util.Log.d("XViewPlayback", "boost_begin speed=$accelerated")
            }
        }
    })
    private fun interactiveChildAt(x: Float, y: Float): Boolean {
        fun hit(view: android.view.View, px: Float, py: Float): Boolean {
            if (view.visibility != android.view.View.VISIBLE || px < 0 || py < 0 || px >= view.width || py >= view.height) return false
            if (view is android.view.ViewGroup) for (i in view.childCount - 1 downTo 0) {
                val child = view.getChildAt(i)
                if (hit(child, px + view.scrollX - child.x, py + view.scrollY - child.y)) return true
            }
            return view !== this && (view.isClickable || view is androidx.media3.ui.TimeBar)
        }
        return hit(this, x, y)
    }
    /** True while a long-press boost owns the current playback speed. */
    val boosting: Boolean get() = boost.active
    private fun swipeAllowed(): Boolean = canSwipe?.invoke() ?: true
    private fun setHint(direction: SwipeDirection?) {
        val value = direction?.let { if (it == SwipeDirection.NEXT) 1 else -1 }
        if (value != activeHint) {
            activeHint = value
            swipeHint?.invoke(value)
        }
    }
    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            tracking = !interactiveChildAt(event.x, event.y); doubleTap = false; longPressed = false
            downX = event.x; downY = event.y; downTime = event.eventTime
            activeHint = null
        }
        if (!tracking) return super.dispatchTouchEvent(event)
        if (event.pointerCount > 1) {
            finishBoost()
            setHint(null)
            val cancelled = MotionEvent.obtain(event).apply { action = MotionEvent.ACTION_CANCEL }
            detector.onTouchEvent(cancelled); cancelled.recycle()
            return true
        }
        detector.onTouchEvent(event)
        val dx = event.x - downX
        val dy = event.y - downY
        when (event.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                val enabled = swipeAllowed() && !longPressed && !doubleTap
                setHint(PlaybackSwipePolicy.hint(dx, dy, density, enabled))
            }
            MotionEvent.ACTION_UP -> {
                val elapsed = (event.eventTime - downTime).coerceAtLeast(1L)
                val enabled = swipeAllowed() && !longPressed && !doubleTap
                val direction = PlaybackSwipePolicy.direction(dx, dy, elapsed, density, enabled)
                setHint(null)
                if (direction != null) {
                    if (BuildConfig.DEBUG) android.util.Log.d("XViewPlayback", "swipe direction=$direction dy=${dy / density}")
                    swipe?.invoke(if (direction == SwipeDirection.NEXT) 1 else -1)
                }
                finishBoost(); tracking = false
            }
            MotionEvent.ACTION_CANCEL -> {
                setHint(null); finishBoost(); tracking = false
            }
        }
        return true
    }
    fun finishBoost() {
        boost.end()?.let { changeSpeed?.invoke(it); feedback?.invoke(null)
            if (BuildConfig.DEBUG) android.util.Log.d("XViewPlayback", "boost_end speed=$it")
        }
    }
    override fun onDetachedFromWindow() { finishBoost(); setHint(null); super.onDetachedFromWindow() }
}
