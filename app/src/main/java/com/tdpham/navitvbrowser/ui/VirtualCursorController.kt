package com.tdpham.navitvbrowser.ui

import android.animation.ObjectAnimator
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Choreographer
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.webkit.WebView
import android.widget.ImageView
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Smooth, frame-rate-independent virtual pointer for Android TV remotes and gamepads.
 *
 * Key UX optimizations:
 *  - Zero dead-freeze on hold: a crisp micro-step on tap transitions seamlessly after 85ms into
 *    a cubic precision-to-cruise velocity ramp (105 -> 920 dp/s) with instant stop on release.
 *  - The arrow tip hotspot reaches every pixel of the screen, including right/bottom video player
 *    controls.
 *  - Smart Link Magnet 2.0 gently slows the pointer (0.70x) and blooms a subtle magnetic halo ring
 *    around the arrow tip whenever hovering over interactive links, buttons, or controls.
 *  - Sub-pixel frame-rate-independent edge scrolling handles both document scrollers and inner SPA
 *    scroll containers (via synthetic mouse-wheel events).
 *  - Animated page-up / page-down scrolling works with Page/Channel and Fast-Forward/Rewind keys.
 */
class VirtualCursorController(
    private val container: View,
    private val cursor: ImageView,
    private val webView: WebView,
    private val clickRipple: View? = null,
    private val hoverRing: View? = null
) : Choreographer.FrameCallback {

    companion object {
        /** Arrow tip position inside ic_cursor_pointer (24x24 viewport). */
        private const val HOTSPOT_X_FRACTION = 4f / 24f
        private const val HOTSPOT_Y_FRACTION = 2f / 24f
        private const val DEFAULT_CURSOR_SIZE_DP = 32f

        private const val TAP_STEP_DP = 6.0f
        private const val HOLD_DELAY_MS = 85L
        private const val RAMP_MS = 950f
        private const val MIN_SPEED_DP_PER_S = 105f
        private const val MAX_SPEED_DP_PER_S = 920f
        private const val JOYSTICK_MAX_SPEED_DP_PER_S = 840f
        private const val JOYSTICK_DEADZONE = 0.16f

        private const val EDGE_ZONE_DP = 8f
        private const val MIN_EDGE_SCROLL_DP_PER_S = 420f
        private const val MAX_EDGE_SCROLL_DP_PER_S = 1280f

        private const val IDLE_FADE_DELAY_MS = 5500L
        private const val IDLE_ALPHA = 0.35f
        private const val HOVER_INTERVAL_MS = 40L
        private const val WHEEL_INTERVAL_MS = 65L
        private const val MAX_FRAME_DT_MS = 50f
    }

    var isEnabled: Boolean = false
        private set

    /** True while a synthetic touch event is being dispatched, preventing MainActivity from misinterpreting it. */
    var isDispatchingSyntheticEvent: Boolean = false
        private set

    /** 0.4 (slow) .. 2.0 (fast); applied to glide speed and joystick speed. */
    var speedMultiplier: Float = 0.92f
        set(value) {
            field = value.coerceIn(0.4f, 2f)
        }

    /** True when the cursor is hovering over a clickable link or button in the WebView (Smart Link Magnet). */
    var isHoveringInteractive: Boolean = false
        private set

    fun setHoveringInteractive(hovering: Boolean) {
        if (isHoveringInteractive == hovering) return
        isHoveringInteractive = hovering
        if (isEnabled && cursor.visibility == View.VISIBLE) {
            val targetScale = if (hovering) 1.18f else 1f
            cursor.animate()
                .scaleX(targetScale)
                .scaleY(targetScale)
                .setInterpolator(if (hovering) overshootInterpolator else decelerateInterpolator)
                .setDuration(120)
                .start()
            updateHoverRing(visible = hovering)
        } else {
            updateHoverRing(visible = false)
        }
    }

    var onCursorActivity: (() -> Unit)? = null

    /** Invoked when user presses DPAD_UP while the pointer is already at the top edge, allowing focus to jump to toolbar. */
    var onEscapeToToolbar: (() -> Unit)? = null

    private val density = container.resources.displayMetrics.density
    private val decelerateInterpolator = DecelerateInterpolator(1.35f)
    private val overshootInterpolator = OvershootInterpolator(1.25f)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val containerLoc = IntArray(2)
    private val webLoc = IntArray(2)
    private val mappedWebPoint = FloatArray(2)
    private val mouseProps = arrayOf(
        MotionEvent.PointerProperties().apply {
            id = 0
            toolType = MotionEvent.TOOL_TYPE_MOUSE
        }
    )
    private val mouseCoords = arrayOf(MotionEvent.PointerCoords())
    private val touchProps = arrayOf(
        MotionEvent.PointerProperties().apply {
            id = 0
            toolType = MotionEvent.TOOL_TYPE_FINGER
        }
    )
    private val touchCoords = arrayOf(
        MotionEvent.PointerCoords().apply {
            pressure = 1f
            size = 1f
        }
    )
    private var isFrameCallbackPosted = false
    private var lastFrameNanos = 0L
    private var edgeScrollCarryX = 0f
    private var edgeScrollCarryY = 0f
    private var pageScrollAnimator: ObjectAnimator? = null

    private var isClickPending = false
    private var pendingDownRunnable: Runnable? = null
    private var pendingUpRunnable: Runnable? = null
    private var pendingClickTargetView: View? = null
    private var pendingClickX: Float = 0f
    private var pendingClickY: Float = 0f
    private val resetPressRunnable = Runnable { animatePress(false) }

    private var holdingUp = false
    private var holdingDown = false
    private var holdingLeft = false
    private var holdingRight = false
    private var pressStartTime = 0L
    private var lastKeyEventTime = 0L

    private var joystickX = 0f
    private var joystickY = 0f

    private var hasPlacedCursor = false
    private var lastHoverTime = 0L
    private var lastWheelTime = 0L

    /**
     * If a Bluetooth/IR remote drops ACTION_UP we stop after this much silence. It must exceed the
     * device's initial key-repeat delay, otherwise a held key would stutter before repeats arrive.
     */
    private val watchdogMs: Long = max(900L, ViewConfiguration.getKeyRepeatTimeout().toLong() + 450L)

    private val idleFadeRunnable = Runnable {
        if (isEnabled && cursor.visibility == View.VISIBLE) {
            cursor.animate().alpha(IDLE_ALPHA).setDuration(450).start()
            hoverRing?.takeIf { it.visibility == View.VISIBLE }?.animate()?.alpha(0.18f)?.setDuration(450)?.start()
        }
    }

    init {
        cursor.isClickable = false
        cursor.isFocusable = false
        clickRipple?.apply {
            isClickable = false
            isFocusable = false
            visibility = View.GONE
        }
        hoverRing?.apply {
            isClickable = false
            isFocusable = false
            visibility = View.GONE
        }
    }

    /** Hotspot (arrow tip) offset inside the cursor view, in pixels. */
    private val effectiveCursorWidth: Float
        get() = if (cursor.width > 0) cursor.width.toFloat() else DEFAULT_CURSOR_SIZE_DP * density
    private val effectiveCursorHeight: Float
        get() = if (cursor.height > 0) cursor.height.toFloat() else DEFAULT_CURSOR_SIZE_DP * density
    private val hotspotOffsetX: Float get() = effectiveCursorWidth * HOTSPOT_X_FRACTION
    private val hotspotOffsetY: Float get() = effectiveCursorHeight * HOTSPOT_Y_FRACTION

    /** Hotspot position in [container] coordinates. */
    val hotspotX: Float get() = cursor.x + hotspotOffsetX
    val hotspotY: Float get() = cursor.y + hotspotOffsetY

    fun setEnabled(enabled: Boolean) {
        if (isEnabled == enabled) return
        isEnabled = enabled
        if (enabled) {
            cursor.visibility = View.VISIBLE
            cursor.alpha = 0f
            cursor.scaleX = 0.65f
            cursor.scaleY = 0.65f
            cursor.animate().alpha(1f).scaleX(1f).scaleY(1f)
                .setInterpolator(overshootInterpolator)
                .setDuration(190)
                .start()
            if (!hasPlacedCursor) centerCursor() else clampIntoBounds()
            webView.requestFocus()
            scheduleIdleFade()
        } else {
            stopMotion()
            cancelPendingClick()
            cancelPageScrollAnimator()
            mainHandler.removeCallbacks(resetPressRunnable)
            mainHandler.removeCallbacks(idleFadeRunnable)
            setHoveringInteractive(false)
            cursor.animate().cancel()
            cursor.visibility = View.GONE
            hoverRing?.animate()?.cancel()
            hoverRing?.visibility = View.GONE
        }
    }

    fun handleKey(event: KeyEvent): Boolean {
        if (!isEnabled) return false
        val isDown = event.action == KeyEvent.ACTION_DOWN

        when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> {
                if (isDown && event.repeatCount == 0 && cursor.y <= -hotspotOffsetY + 4f) {
                    stopMotion()
                    onEscapeToToolbar?.invoke()
                    return true
                }
                onDirectionKey(isDown, event) { holdingUp = it }
                return true
            }
            KeyEvent.KEYCODE_DPAD_DOWN -> { onDirectionKey(isDown, event) { holdingDown = it }; return true }
            KeyEvent.KEYCODE_DPAD_LEFT -> { onDirectionKey(isDown, event) { holdingLeft = it }; return true }
            KeyEvent.KEYCODE_DPAD_RIGHT -> { onDirectionKey(isDown, event) { holdingRight = it }; return true }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER,
            KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_BUTTON_X -> {
                handleSelectKey(event)
                return true
            }
            KeyEvent.KEYCODE_PAGE_UP, KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_MEDIA_REWIND -> {
                if (isDown) scrollPage(-1)
                return true
            }
            KeyEvent.KEYCODE_PAGE_DOWN, KeyEvent.KEYCODE_CHANNEL_DOWN, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
                if (isDown) scrollPage(1)
                return true
            }
        }
        return false
    }

    private inline fun onDirectionKey(isDown: Boolean, event: KeyEvent, setHeld: (Boolean) -> Unit) {
        val now = SystemClock.uptimeMillis()
        lastKeyEventTime = now
        wakeCursor()
        if (isDown) {
            setHeld(true)
            if (pressStartTime == 0L) pressStartTime = now
            if (event.repeatCount == 0) {
                // Immediate, crisp micro-step so single taps feel instant and precise.
                nudgeTowardsHeldDirections()
            }
            startFrameLoop()
        } else {
            setHeld(false)
            if (!anyDirectionHeld()) {
                pressStartTime = 0L
                edgeScrollCarryX = 0f
                edgeScrollCarryY = 0f
                if (!isJoystickActive()) stopFrameLoop()
                dispatchHover(force = true)
            }
        }
    }

    private fun nudgeTowardsHeldDirections() {
        var dx = 0f
        var dy = 0f
        if (holdingLeft) dx -= 1f
        if (holdingRight) dx += 1f
        if (holdingUp) dy -= 1f
        if (holdingDown) dy += 1f
        if (dx == 0f && dy == 0f) return
        if (dx != 0f && dy != 0f) {
            dx *= 0.7071f
            dy *= 0.7071f
        }
        val magnetStepFactor = if (isHoveringInteractive) 0.72f else 1f
        val step = TAP_STEP_DP * density * (0.72f + 0.28f * speedMultiplier) * magnetStepFactor
        applyMove(dx * step, dy * step, 0L, 16.6f)
    }

    private fun handleSelectKey(event: KeyEvent) {
        wakeCursor()
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            mainHandler.removeCallbacks(resetPressRunnable)
            animatePress(true)
            simulateClick()
            mainHandler.postDelayed(resetPressRunnable, 110L)
        }
    }

    /** Analog stick input (-1..1). Keeps gliding while the stick is held still. */
    fun setJoystick(x: Float, y: Float) {
        if (!isEnabled) return
        joystickX = if (abs(x) > JOYSTICK_DEADZONE) x else 0f
        joystickY = if (abs(y) > JOYSTICK_DEADZONE) y else 0f
        if (isJoystickActive()) {
            wakeCursor()
            startFrameLoop()
        } else if (!anyDirectionHeld()) {
            edgeScrollCarryX = 0f
            edgeScrollCarryY = 0f
            stopFrameLoop()
            dispatchHover(force = true)
        }
    }

    private fun isJoystickActive() = joystickX != 0f || joystickY != 0f
    private fun anyDirectionHeld() = holdingUp || holdingDown || holdingLeft || holdingRight

    private fun startFrameLoop() {
        if (!isFrameCallbackPosted) {
            isFrameCallbackPosted = true
            lastFrameNanos = 0L
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    private fun stopFrameLoop() {
        if (isFrameCallbackPosted) {
            Choreographer.getInstance().removeFrameCallback(this)
            isFrameCallbackPosted = false
        }
        lastFrameNanos = 0L
    }

    private fun stopMotion() {
        holdingUp = false
        holdingDown = false
        holdingLeft = false
        holdingRight = false
        joystickX = 0f
        joystickY = 0f
        pressStartTime = 0L
        edgeScrollCarryX = 0f
        edgeScrollCarryY = 0f
        stopFrameLoop()
    }

    override fun doFrame(frameTimeNanos: Long) {
        isFrameCallbackPosted = false
        if (!isEnabled) return

        val now = SystemClock.uptimeMillis()
        if (anyDirectionHeld() && now - lastKeyEventTime > watchdogMs) {
            // Lost ACTION_UP: release the keys but keep any joystick motion.
            holdingUp = false
            holdingDown = false
            holdingLeft = false
            holdingRight = false
            pressStartTime = 0L
        }

        val dtMs = if (lastFrameNanos == 0L) 16.6f
        else ((frameTimeNanos - lastFrameNanos) / 1_000_000f).coerceIn(1f, MAX_FRAME_DT_MS)
        lastFrameNanos = frameTimeNanos

        var dx = 0f
        var dy = 0f
        var holdMs = 0L

        if (anyDirectionHeld()) {
            var dirX = 0f
            var dirY = 0f
            if (holdingLeft) dirX -= 1f
            if (holdingRight) dirX += 1f
            if (holdingUp) dirY -= 1f
            if (holdingDown) dirY += 1f
            if (dirX != 0f && dirY != 0f) {
                dirX *= 0.7071f
                dirY *= 0.7071f
            }
            holdMs = (now - pressStartTime).coerceAtLeast(0L)
            if (holdMs >= HOLD_DELAY_MS) {
                val p = ((holdMs - HOLD_DELAY_MS) / RAMP_MS).coerceIn(0f, 1f)
                // Smooth precision-to-cruise ease: fine control early, effortless fast glide across 4K TVs
                val smooth = p * p * (3f - 2f * p)
                val eased = smooth * (0.28f + 0.72f * p)
                val magnetFactor = if (isHoveringInteractive) 0.70f else 1f
                val speed = (MIN_SPEED_DP_PER_S + (MAX_SPEED_DP_PER_S - MIN_SPEED_DP_PER_S) * eased) * speedMultiplier * magnetFactor
                val distance = speed * density * dtMs / 1000f
                dx += dirX * distance
                dy += dirY * distance
            }
        }

        if (isJoystickActive()) {
            val rawMagnitude = sqrt(joystickX * joystickX + joystickY * joystickY)
            val magnitude = rawMagnitude.coerceAtMost(1f)
            // Quadratic response curve: fine control near the centre, fast at full tilt.
            val magnetFactor = if (isHoveringInteractive) 0.70f else 1f
            val speed = JOYSTICK_MAX_SPEED_DP_PER_S * magnitude * magnitude * speedMultiplier * magnetFactor
            val distance = speed * density * dtMs / 1000f
            dx += joystickX / rawMagnitude * distance
            dy += joystickY / rawMagnitude * distance
            holdMs = max(holdMs, 600L)
        }

        if (!anyDirectionHeld() && !isJoystickActive()) {
            stopFrameLoop()
            dispatchHover(force = true)
            return
        }

        if (dx != 0f || dy != 0f) applyMove(dx, dy, holdMs, dtMs)

        isFrameCallbackPosted = true
        Choreographer.getInstance().postFrameCallback(this)
    }

    /** Relative move in pixels (kept for callers that drive the pointer directly). */
    fun move(dx: Float, dy: Float) {
        if (!isEnabled) return
        wakeCursor()
        applyMove(dx, dy, 0L, 16.6f)
    }

    private fun applyMove(dx: Float, dy: Float, holdDurationMs: Long, dtMs: Float) {
        if (container.width <= 0 || container.height <= 0) return

        // Let the arrow tip reach every pixel of the screen (including bottom/right video controls).
        val minX = -hotspotOffsetX
        val minY = -hotspotOffsetY
        val maxX = container.width - 1f - hotspotOffsetX
        val maxY = container.height - 1f - hotspotOffsetY

        cursor.x = (cursor.x + dx).coerceIn(minX, maxX)
        cursor.y = (cursor.y + dy).coerceIn(minY, maxY)
        hasPlacedCursor = true
        positionHoverRing()

        val edgeZonePx = EDGE_ZONE_DP * density
        val atTop = cursor.y <= minY + 1f && dy < 0
        val atBottom = cursor.y >= maxY - edgeZonePx && dy > 0 && holdDurationMs >= HOLD_DELAY_MS
        val atLeft = cursor.x <= minX + 1f && dx < 0 && holdDurationMs >= HOLD_DELAY_MS
        val atRight = cursor.x >= maxX - edgeZonePx && dx > 0 && holdDurationMs >= HOLD_DELAY_MS

        if (atTop || atBottom || atLeft || atRight) {
            edgeScroll(
                dirX = if (atLeft) -1 else if (atRight) 1 else 0,
                dirY = if (atTop) -1 else if (atBottom) 1 else 0,
                holdDurationMs = holdDurationMs,
                dtMs = dtMs
            )
        } else {
            edgeScrollCarryX = 0f
            edgeScrollCarryY = 0f
        }

        dispatchHover(force = false)
        onCursorActivity?.invoke()
    }

    private fun edgeScroll(dirX: Int, dirY: Int, holdDurationMs: Long, dtMs: Float) {
        val ramp = (holdDurationMs / 900f).coerceIn(0f, 1f)
        val scrollSpeedPxPerSec =
            (MIN_EDGE_SCROLL_DP_PER_S + (MAX_EDGE_SCROLL_DP_PER_S - MIN_EDGE_SCROLL_DP_PER_S) * ramp) *
                density * (0.75f + 0.25f * speedMultiplier)
        val stepPx = scrollSpeedPxPerSec * dtMs / 1000f

        var needsWheelY = false
        var needsWheelX = false

        if (dirY != 0) {
            if (webView.canScrollVertically(dirY)) {
                edgeScrollCarryY += dirY * stepPx
                val intDelta = edgeScrollCarryY.toInt()
                if (intDelta != 0) {
                    edgeScrollCarryY -= intDelta
                    webView.scrollBy(0, intDelta)
                }
            } else {
                needsWheelY = true
            }
        }
        if (dirX != 0) {
            if (webView.canScrollHorizontally(dirX)) {
                edgeScrollCarryX += dirX * stepPx
                val intDelta = edgeScrollCarryX.toInt()
                if (intDelta != 0) {
                    edgeScrollCarryX -= intDelta
                    webView.scrollBy(intDelta, 0)
                }
            } else {
                needsWheelX = true
            }
        }

        if (needsWheelY || needsWheelX) {
            // Document itself can't scroll: forward wheel events so inner SPA containers scroll smoothly.
            val amount = (0.75f + ramp * 1.15f).coerceIn(0.75f, 1.9f)
            dispatchWheel(
                vScroll = if (needsWheelY) -dirY * amount else 0f,
                hScroll = if (needsWheelX) dirX * amount else 0f,
                throttle = true
            )
        }
    }

    private fun scrollPage(direction: Int) {
        wakeCursor()
        if (webView.canScrollVertically(direction)) {
            val pageDelta = (webView.height * 0.78f).toInt().coerceAtLeast((180f * density).toInt())
            val startY = webView.scrollY
            val targetY = (startY + direction * pageDelta).coerceAtLeast(0)
            cancelPageScrollAnimator()
            pageScrollAnimator = ObjectAnimator.ofInt(webView, "scrollY", startY, targetY).apply {
                duration = 220L
                interpolator = decelerateInterpolator
                start()
            }
        } else {
            dispatchWheel(vScroll = -direction * 4.5f, hScroll = 0f, throttle = false)
        }
        onCursorActivity?.invoke()
    }

    private fun cancelPageScrollAnimator() {
        pageScrollAnimator?.cancel()
        pageScrollAnimator = null
    }

    /**
     * Maps the cursor hotspot into WebView coordinates inside [mappedWebPoint] without heap allocations.
     * Returns true if the WebView is visible/laid out and (when [requireInside] is true) the hotspot is inside it.
     */
    private fun mapHotspotToWebView(requireInside: Boolean): Boolean {
        val w = webView.width
        val h = webView.height
        if (w <= 2 || h <= 2 || webView.visibility != View.VISIBLE) return false
        container.getLocationInWindow(containerLoc)
        webView.getLocationInWindow(webLoc)
        val rawX = hotspotX + containerLoc[0] - webLoc[0]
        val rawY = hotspotY + containerLoc[1] - webLoc[1]
        if (requireInside && (rawX < 0f || rawY < 0f || rawX >= w || rawY >= h)) {
            return false
        }
        mappedWebPoint[0] = rawX.coerceIn(1f, (w - 2f).coerceAtLeast(1f))
        mappedWebPoint[1] = rawY.coerceIn(1f, (h - 2f).coerceAtLeast(1f))
        return true
    }

    private fun dispatchWheel(vScroll: Float, hScroll: Float, throttle: Boolean) {
        val now = SystemClock.uptimeMillis()
        if (throttle && now - lastWheelTime < WHEEL_INTERVAL_MS) return
        lastWheelTime = now
        if (!mapHotspotToWebView(requireInside = false)) return
        try {
            val coords = mouseCoords[0]
            coords.clear()
            coords.x = mappedWebPoint[0]
            coords.y = mappedWebPoint[1]
            coords.setAxisValue(MotionEvent.AXIS_VSCROLL, vScroll)
            coords.setAxisValue(MotionEvent.AXIS_HSCROLL, hScroll)
            val event = MotionEvent.obtain(
                now, now, MotionEvent.ACTION_SCROLL, 1, mouseProps, mouseCoords,
                0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_MOUSE, 0
            )
            webView.dispatchGenericMotionEvent(event)
            // Not recycled on purpose: Chromium may retain synthetic events asynchronously.
        } catch (_: Throwable) {
            // Synthetic wheel is best-effort only.
        }
    }

    /**
     * Sends mouse hover moves so hover menus, tooltips and "show controls on mouse move" video
     * players react to the pointer like they would on a desktop.
     */
    private fun dispatchHover(force: Boolean) {
        if (!isEnabled) return
        val now = SystemClock.uptimeMillis()
        if (!force && now - lastHoverTime < HOVER_INTERVAL_MS) return
        if (!mapHotspotToWebView(requireInside = true)) {
            if (isHoveringInteractive) setHoveringInteractive(false)
            return
        }
        lastHoverTime = now
        try {
            val coords = mouseCoords[0]
            coords.clear()
            coords.x = mappedWebPoint[0]
            coords.y = mappedWebPoint[1]
            val event = MotionEvent.obtain(
                now, now, MotionEvent.ACTION_HOVER_MOVE, 1, mouseProps, mouseCoords,
                0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_MOUSE, 0
            )
            webView.dispatchGenericMotionEvent(event)
        } catch (_: Throwable) {
            // Hover is cosmetic; never let it break pointer movement.
        }
    }

    fun hideForPhysicalPointer() {
        if (isEnabled) {
            stopMotion()
            cancelPendingClick()
            cancelPageScrollAnimator()
            mainHandler.removeCallbacks(idleFadeRunnable)
            setHoveringInteractive(false)
            cursor.animate().cancel()
            cursor.visibility = View.GONE
            hoverRing?.animate()?.cancel()
            hoverRing?.visibility = View.GONE
        }
    }

    fun showIfEnabled() {
        if (isEnabled) {
            cursor.visibility = View.VISIBLE
            clampIntoBounds()
            wakeCursor()
        }
    }

    fun onPause() {
        stopMotion()
        cancelPendingClick()
        cancelPageScrollAnimator()
        mainHandler.removeCallbacks(resetPressRunnable)
        mainHandler.removeCallbacks(idleFadeRunnable)
        cursor.animate().cancel()
        clickRipple?.animate()?.cancel()
        hoverRing?.animate()?.cancel()
        hoverRing?.visibility = View.GONE
    }

    fun onDestroy() {
        onPause()
        mainHandler.removeCallbacksAndMessages(null)
    }

    private fun wakeCursor() {
        if (!isEnabled) return
        if (cursor.visibility != View.VISIBLE) cursor.visibility = View.VISIBLE
        if (cursor.alpha < 1f) {
            cursor.animate().alpha(1f).setDuration(90).start()
        }
        if (isHoveringInteractive) {
            hoverRing?.takeIf { it.visibility == View.VISIBLE && it.alpha < 0.9f }
                ?.animate()?.alpha(0.92f)?.setDuration(90)?.start()
        }
        scheduleIdleFade()
    }

    private fun scheduleIdleFade() {
        mainHandler.removeCallbacks(idleFadeRunnable)
        mainHandler.postDelayed(idleFadeRunnable, IDLE_FADE_DELAY_MS)
    }

    private fun positionHoverRing() {
        val ring = hoverRing ?: return
        val w = if (ring.width > 0) ring.width.toFloat() else 34f * density
        val h = if (ring.height > 0) ring.height.toFloat() else 34f * density
        ring.x = hotspotX - w / 2f
        ring.y = hotspotY - h / 2f
    }

    private fun updateHoverRing(visible: Boolean) {
        val ring = hoverRing ?: return
        if (!ring.isAttachedToWindow) return
        ring.animate().cancel()
        if (visible) {
            if (ring.width <= 0) {
                ring.visibility = View.INVISIBLE
                ring.post {
                    if (isEnabled && isHoveringInteractive && ring.isAttachedToWindow && ring.width > 0) {
                        updateHoverRing(true)
                    }
                }
                return
            }
            positionHoverRing()
            if (ring.visibility != View.VISIBLE) {
                ring.scaleX = 0.65f
                ring.scaleY = 0.65f
                ring.alpha = 0f
                ring.visibility = View.VISIBLE
            }
            ring.animate()
                .scaleX(1f)
                .scaleY(1f)
                .alpha(0.92f)
                .setInterpolator(overshootInterpolator)
                .setDuration(140)
                .start()
        } else if (ring.visibility == View.VISIBLE) {
            ring.animate()
                .scaleX(0.65f)
                .scaleY(0.65f)
                .alpha(0f)
                .setDuration(110)
                .withEndAction { ring.visibility = View.GONE }
                .start()
        }
    }

    private fun animatePress(pressed: Boolean) {
        val target = when {
            pressed -> 0.80f
            isHoveringInteractive -> 1.18f
            else -> 1f
        }
        cursor.animate()
            .scaleX(target)
            .scaleY(target)
            .setInterpolator(if (pressed) decelerateInterpolator else overshootInterpolator)
            .setDuration(if (pressed) 65 else 130)
            .start()
    }

    private fun showClickRipple() {
        val ripple = clickRipple ?: return
        if (!ripple.isAttachedToWindow) return
        if (ripple.width <= 0) {
            // First use: lay it out invisibly, then animate on the next frame.
            ripple.visibility = View.INVISIBLE
            ripple.post { if (isEnabled && ripple.isAttachedToWindow && ripple.width > 0) showClickRipple() }
            return
        }
        ripple.animate().cancel()
        ripple.x = hotspotX - ripple.width / 2f
        ripple.y = hotspotY - ripple.height / 2f
        ripple.scaleX = 0.30f
        ripple.scaleY = 0.30f
        ripple.alpha = 0.95f
        ripple.visibility = View.VISIBLE
        ripple.animate()
            .scaleX(1.42f)
            .scaleY(1.42f)
            .alpha(0f)
            .setInterpolator(decelerateInterpolator)
            .setDuration(320)
            .withEndAction { ripple.visibility = View.GONE }
            .start()
    }

    private fun cancelPendingClick() {
        pendingDownRunnable?.let {
            mainHandler.removeCallbacks(it)
            pendingDownRunnable = null
        }
        pendingUpRunnable?.let {
            mainHandler.removeCallbacks(it)
            pendingUpRunnable = null
            val targetView = pendingClickTargetView
            val x = pendingClickX
            val y = pendingClickY
            pendingClickTargetView = null
            if (targetView != null) {
                try {
                    val now = SystemClock.uptimeMillis()
                    val cancelEvent = obtainTouch(now, now, MotionEvent.ACTION_CANCEL, x, y)
                    isDispatchingSyntheticEvent = true
                    try {
                        targetView.dispatchTouchEvent(cancelEvent)
                    } finally {
                        isDispatchingSyntheticEvent = false
                    }
                } catch (_: Throwable) {
                    // Ignore cancellation dispatch issues during teardown
                }
            }
        }
        pendingClickTargetView = null
        isClickPending = false
    }

    private fun obtainTouch(downTime: Long, eventTime: Long, action: Int, x: Float, y: Float): MotionEvent {
        val coords = touchCoords[0]
        coords.x = x
        coords.y = y
        coords.pressure = 1f
        coords.size = 1f
        return MotionEvent.obtain(
            downTime, eventTime, action, 1, touchProps, touchCoords,
            0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0
        )
    }

    fun simulateClick() {
        if (!isEnabled || isClickPending) return
        isClickPending = true

        val downRunnable = Runnable {
            pendingDownRunnable = null
            if (!isEnabled) {
                isClickPending = false
                return@Runnable
            }

            // Tap exactly where the arrow tip is pointing
            val isOverWeb = mapHotspotToWebView(requireInside = true)
            val targetView = if (isOverWeb) webView else container
            val clickX = if (isOverWeb) mappedWebPoint[0] else hotspotX
            val clickY = if (isOverWeb) mappedWebPoint[1] else hotspotY
            val downTime = SystemClock.uptimeMillis()

            val downEvent = obtainTouch(downTime, downTime, MotionEvent.ACTION_DOWN, clickX, clickY)

            isDispatchingSyntheticEvent = true
            try {
                targetView.dispatchTouchEvent(downEvent)
            } catch (_: Throwable) {
                isClickPending = false
                return@Runnable
            } finally {
                isDispatchingSyntheticEvent = false
            }

            pendingClickTargetView = targetView
            pendingClickX = clickX
            pendingClickY = clickY

            val upRunnable = Runnable {
                pendingUpRunnable = null
                pendingClickTargetView = null
                try {
                    val upTime = SystemClock.uptimeMillis()
                    val upEvent = obtainTouch(downTime, upTime, MotionEvent.ACTION_UP, clickX, clickY)
                    isDispatchingSyntheticEvent = true
                    try {
                        targetView.dispatchTouchEvent(upEvent)
                    } finally {
                        isDispatchingSyntheticEvent = false
                    }
                    if (isEnabled && isOverWeb) {
                        webView.requestFocus()
                    }
                } catch (_: Throwable) {
                    // Ignore exceptions during teardown
                } finally {
                    isClickPending = false
                }
            }

            pendingUpRunnable = upRunnable
            // 45ms touch contact window for Chromium Blink gesture detection to register clean tap
            mainHandler.postDelayed(upRunnable, 45L)

            showClickRipple()
            onCursorActivity?.invoke()
        }

        pendingDownRunnable = downRunnable
        // Decouple touch dispatch from current KeyEvent loop to prevent re-entrant dispatch crashes in Chromium
        mainHandler.post(downRunnable)
    }

    fun centerCursor() {
        val performCenter = Runnable {
            if (container.width > 0 && container.height > 0) {
                cursor.x = container.width / 2f - hotspotOffsetX
                cursor.y = container.height / 2f - hotspotOffsetY
                hasPlacedCursor = true
                positionHoverRing()
            }
        }
        if (container.width > 0 && container.height > 0 && cursor.width > 0) {
            performCenter.run()
        } else {
            container.post(performCenter)
        }
    }

    /** Keeps a previously placed pointer on-screen after layout changes (e.g. fullscreen toggles). */
    private fun clampIntoBounds() {
        container.post {
            if (container.width <= 0 || container.height <= 0) return@post
            cursor.x = cursor.x.coerceIn(-hotspotOffsetX, container.width - 1f - hotspotOffsetX)
            cursor.y = cursor.y.coerceIn(-hotspotOffsetY, container.height - 1f - hotspotOffsetY)
            positionHoverRing()
        }
    }
}
