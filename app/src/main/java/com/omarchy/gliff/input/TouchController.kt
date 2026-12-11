package com.omarchy.gliff.input

import android.os.Handler
import android.os.Looper
import android.view.HapticFeedbackConstants
import android.view.InputDevice
import android.view.MotionEvent
import android.view.ViewConfiguration
import com.omarchy.gliff.protocol.Axis
import com.omarchy.gliff.protocol.ClientMsg
import com.omarchy.gliff.video.Avc444SurfaceView
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sign

enum class InputMode {
    /** Relative laptop-style trackpad with DP-normalized sensitivity + multi-finger gestures. */
    TRACKPAD,
    /** Direct 1:1 finger-to-remote-pixel mapping. */
    DIRECT_TOUCH,
}

/**
 * Unified input controller for:
 * 1. **External Mouse / Trackpad / Stylus** (`SOURCE_MOUSE`, `TOOL_TYPE_MOUSE`, `TOOL_TYPE_STYLUS`):
 *    1:1 absolute hover & drag, left/right/middle/back/forward buttons, and discrete scroll wheel.
 * 2. **Finger Trackpad Mode** (default for touch):
 *    DP-normalized relative cursor movement with smooth velocity curve, clean 1-tap left /
 *    2-tap right / 3-tap middle clicks (never hijacked by accidental drags), haptic long-press+drag
 *    for dragging windows/selecting text, and clean disambiguation between 2-finger scroll and
 *    focal-point pinch-to-zoom.
 * 3. **Direct Touch Mode**:
 *    Exact 1:1 taps & drags inside the remote frame, haptic long-press right-click, focal-point
 *    pinch-to-zoom, and 2-finger scroll.
 */
class TouchController(
    private val surfaceView: Avc444SurfaceView,
    private val sendMsg: (ClientMsg) -> Unit,
    private val onZoomChanged: (Float) -> Unit,
) {
    private val density: Float
        get() = surfaceView.resources.displayMetrics.density.coerceAtLeast(1f)
    private val touchSlopPx: Float
        get() = ViewConfiguration.get(surfaceView.context).scaledTouchSlop
            .toFloat().coerceAtLeast(12f * density)

    var mode: InputMode = InputMode.TRACKPAD
        set(value) {
            field = value
            syncCursorOverlay()
        }

    var isHeadless: Boolean = false
        set(value) {
            field = value
            syncCursorOverlay()
        }

    private var hasServerCursorShape: Boolean = false
    private var lastInputWasPointerDevice: Boolean = false
    private var overlayCurrentlyVisible: Boolean = false
    private var lastReportedZoom: Float = 1f
    private var cursorX: Double = 0.0
    private var cursorY: Double = 0.0
    private var cursorInitialized = false
    private var activePointerInteraction = false

    // External mouse button bitmask currently pressed (MotionEvent.BUTTON_*)
    private var pressedMouseButtons = 0

    private val handler = Handler(Looper.getMainLooper())
    private var longPressRunnable: Runnable? = null

    // Finger gesture state
    private enum class TwoFingerGesture { UNDECIDED, SCROLL, PINCH_PAN }

    private var downTimeMs = 0L
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var lastMoveTimeMs = 0L
    private var maxPointers = 0
    private var moved = false
    private var draggingLeft = false

    // 2-finger gesture state
    private var twoFingerMode = TwoFingerGesture.UNDECIDED
    private var startSpan = 0f
    private var startMidX = 0f
    private var startMidY = 0f
    private var prevSpan = 0f
    private var prevMidX = 0f
    private var prevMidY = 0f

    fun reset() {
        cancelLongPress()
        if (draggingLeft) {
            draggingLeft = false
            sendMsg(ClientMsg.PointerButton(Evdev.BTN_LEFT, pressed = false))
        }
        releaseAllMouseButtons()
        hasServerCursorShape = false
        lastInputWasPointerDevice = false
        overlayCurrentlyVisible = false
        lastReportedZoom = 1f
        cursorInitialized = false
        activePointerInteraction = false
        surfaceView.updateCursorPosition(0.0, 0.0, visible = false, fallback = false)
    }

    fun onRemoteCursorShapeReceived(valid: Boolean) {
        hasServerCursorShape = valid
        syncCursorOverlay()
    }

    fun onRemoteCursorPos(x: Double, y: Double, visible: Boolean) {
        if (!activePointerInteraction || !cursorInitialized) {
            cursorX = x
            cursorY = y
            cursorInitialized = true
        }
        val showOverlay = !lastInputWasPointerDevice && !isHeadless &&
            (visible || mode == InputMode.TRACKPAD)
        if (!showOverlay && !overlayCurrentlyVisible) return
        overlayCurrentlyVisible = showOverlay
        surfaceView.updateCursorPosition(
            logicalX = if (mode == InputMode.TRACKPAD && activePointerInteraction) cursorX else x,
            logicalY = if (mode == InputMode.TRACKPAD && activePointerInteraction) cursorY else y,
            visible = showOverlay,
            fallback = !hasServerCursorShape,
        )
    }

    /**
     * Handle mouse/stylus hover events (`setOnHoverListener`).
     */
    fun onHoverEvent(ev: MotionEvent): Boolean {
        if (!isPointerDevice(ev)) return false
        lastInputWasPointerDevice = true
        val vp = surfaceView.renderer.viewport
        when (ev.actionMasked) {
            MotionEvent.ACTION_HOVER_ENTER,
            MotionEvent.ACTION_HOVER_MOVE -> {
                val (lx, ly) = vp.screenToLogical(ev.x, ev.y)
                cursorX = lx
                cursorY = ly
                cursorInitialized = true
                sendMsg(ClientMsg.PointerMotion(lx, ly))
                syncCursorOverlay()
                return true
            }
            MotionEvent.ACTION_HOVER_EXIT -> return true
        }
        return false
    }

    /**
     * Handle external mouse wheel scroll and button events (`setOnGenericMotionListener`).
     */
    fun onGenericMotionEvent(ev: MotionEvent): Boolean {
        if (!isPointerDevice(ev)) return false
        lastInputWasPointerDevice = true
        val vp = surfaceView.renderer.viewport
        return when (ev.actionMasked) {
            MotionEvent.ACTION_SCROLL -> {
                // Move pointer to scroll location first so the right window receives the scroll.
                if (vp.containsScreenPoint(ev.x, ev.y)) {
                    val (lx, ly) = vp.screenToLogical(ev.x, ev.y)
                    cursorX = lx
                    cursorY = ly
                    cursorInitialized = true
                    sendMsg(ClientMsg.PointerMotion(lx, ly))
                }
                val vScroll = ev.getAxisValue(MotionEvent.AXIS_VSCROLL)
                val hScroll = ev.getAxisValue(MotionEvent.AXIS_HSCROLL)
                if (abs(vScroll) > 0.001f) {
                    // Android AXIS_VSCROLL > 0 is scroll UP; Wayland vertical axis > 0 is scroll DOWN.
                    val dy = -vScroll.toDouble()
                    sendMsg(
                        ClientMsg.PointerAxis(
                            axis = Axis.Vertical,
                            value = dy * 15.0,
                            discrete = dy.sign.toInt(),
                            stop = false,
                        )
                    )
                }
                if (abs(hScroll) > 0.001f) {
                    val dx = hScroll.toDouble()
                    sendMsg(
                        ClientMsg.PointerAxis(
                            axis = Axis.Horizontal,
                            value = dx * 15.0,
                            discrete = dx.sign.toInt(),
                            stop = false,
                        )
                    )
                }
                true
            }
            MotionEvent.ACTION_BUTTON_PRESS,
            MotionEvent.ACTION_BUTTON_RELEASE -> {
                val (lx, ly) = vp.screenToLogical(ev.x, ev.y)
                cursorX = lx
                cursorY = ly
                cursorInitialized = true
                sendMsg(ClientMsg.PointerMotion(lx, ly))
                syncCursorOverlay()
                handleMouseButtons(ev)
                true
            }
            else -> false
        }
    }

    fun onTouchEvent(ev: MotionEvent): Boolean {
        // Real Bluetooth/USB mice and styluses always use 1:1 absolute pointer handling.
        if (isPointerDevice(ev)) {
            lastInputWasPointerDevice = true
            return handleMouseOrStylusTouch(ev)
        }
        lastInputWasPointerDevice = false
        return handleFingerTouch(ev)
    }

    private fun handleMouseOrStylusTouch(ev: MotionEvent): Boolean {
        val vp = surfaceView.renderer.viewport
        val (lx, ly) = vp.screenToLogical(ev.x, ev.y)
        cursorX = lx
        cursorY = ly
        cursorInitialized = true
        sendMsg(ClientMsg.PointerMotion(lx, ly))
        syncCursorOverlay()

        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN,
            MotionEvent.ACTION_MOVE,
            MotionEvent.ACTION_UP -> {
                if (ev.buttonState != 0 || pressedMouseButtons != 0) {
                    handleMouseButtons(ev)
                } else if (ev.getToolType(0) == MotionEvent.TOOL_TYPE_STYLUS) {
                    // Stylus tip contact acts as left button press/release.
                    when (ev.actionMasked) {
                        MotionEvent.ACTION_DOWN -> {
                            pressedMouseButtons = MotionEvent.BUTTON_PRIMARY
                            sendMsg(ClientMsg.PointerButton(Evdev.BTN_LEFT, pressed = true))
                        }
                        MotionEvent.ACTION_UP -> {
                            pressedMouseButtons = 0
                            sendMsg(ClientMsg.PointerButton(Evdev.BTN_LEFT, pressed = false))
                        }
                    }
                }
            }
            MotionEvent.ACTION_CANCEL -> releaseAllMouseButtons()
        }
        return true
    }

    private fun handleMouseButtons(ev: MotionEvent) {
        val next = ev.buttonState
        val changed = next xor pressedMouseButtons
        if (changed == 0) return

        syncButton(changed, next, MotionEvent.BUTTON_PRIMARY, Evdev.BTN_LEFT)
        syncButton(changed, next, MotionEvent.BUTTON_SECONDARY, Evdev.BTN_RIGHT)
        syncButton(changed, next, MotionEvent.BUTTON_STYLUS_PRIMARY, Evdev.BTN_RIGHT)
        syncButton(changed, next, MotionEvent.BUTTON_TERTIARY, Evdev.BTN_MIDDLE)
        syncButton(changed, next, MotionEvent.BUTTON_BACK, Evdev.BTN_SIDE)
        syncButton(changed, next, MotionEvent.BUTTON_FORWARD, Evdev.BTN_EXTRA)
        pressedMouseButtons = next
    }

    private fun syncButton(changed: Int, next: Int, androidMask: Int, evdevButton: Int) {
        if ((changed and androidMask) != 0) {
            val pressed = (next and androidMask) != 0
            sendMsg(ClientMsg.PointerButton(evdevButton, pressed = pressed))
        }
    }

    private fun releaseAllMouseButtons() {
        if (pressedMouseButtons == 0) return
        val prev = pressedMouseButtons
        pressedMouseButtons = 0
        syncButton(prev, 0, MotionEvent.BUTTON_PRIMARY, Evdev.BTN_LEFT)
        syncButton(prev, 0, MotionEvent.BUTTON_SECONDARY, Evdev.BTN_RIGHT)
        syncButton(prev, 0, MotionEvent.BUTTON_STYLUS_PRIMARY, Evdev.BTN_RIGHT)
        syncButton(prev, 0, MotionEvent.BUTTON_TERTIARY, Evdev.BTN_MIDDLE)
        syncButton(prev, 0, MotionEvent.BUTTON_BACK, Evdev.BTN_SIDE)
        syncButton(prev, 0, MotionEvent.BUTTON_FORWARD, Evdev.BTN_EXTRA)
    }

    private fun handleFingerTouch(ev: MotionEvent): Boolean {
        val vp = surfaceView.renderer.viewport
        if (!cursorInitialized && vp.logicalWidth > 1.0) {
            cursorX = vp.logicalWidth * 0.5
            cursorY = vp.logicalHeight * 0.5
            cursorInitialized = true
        }

        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                cancelLongPress()
                activePointerInteraction = true
                downTimeMs = ev.eventTime
                lastMoveTimeMs = ev.eventTime
                downX = ev.x
                downY = ev.y
                lastX = ev.x
                lastY = ev.y
                maxPointers = 1
                moved = false
                twoFingerMode = TwoFingerGesture.UNDECIDED

                if (mode == InputMode.TRACKPAD) {
                    // Long-press (320ms without moving) enters left-button drag mode with haptic cue.
                    scheduleTrackpadLongPressDrag()
                } else {
                    if (vp.containsScreenPoint(ev.x, ev.y)) {
                        val (lx, ly) = vp.screenToLogical(ev.x, ev.y)
                        cursorX = lx
                        cursorY = ly
                        sendMsg(ClientMsg.PointerMotion(lx, ly))
                        syncCursorOverlay()
                        scheduleDirectRightClick(lx, ly)
                    }
                }
            }

            MotionEvent.ACTION_POINTER_DOWN -> {
                cancelLongPress()
                maxPointers = maxOf(maxPointers, ev.pointerCount)
                if (draggingLeft) {
                    draggingLeft = false
                    sendMsg(ClientMsg.PointerButton(Evdev.BTN_LEFT, pressed = false))
                }
                if (ev.pointerCount == 2) {
                    twoFingerMode = TwoFingerGesture.UNDECIDED
                    startSpan = pointerSpan(ev)
                    startMidX = (ev.getX(0) + ev.getX(1)) * 0.5f
                    startMidY = (ev.getY(0) + ev.getY(1)) * 0.5f
                    prevSpan = startSpan
                    prevMidX = startMidX
                    prevMidY = startMidY
                }
            }

            MotionEvent.ACTION_MOVE -> {
                if (ev.pointerCount == 1 && maxPointers == 1) {
                    val totalDist = hypot((ev.x - downX).toDouble(), (ev.y - downY).toDouble())
                    if (!moved && totalDist > touchSlopPx) {
                        moved = true
                        cancelLongPress()
                        // Reset anchor when crossing slop so the first motion step is smooth (no jump).
                        lastX = ev.x
                        lastY = ev.y
                        lastMoveTimeMs = ev.eventTime
                        if (mode == InputMode.DIRECT_TOUCH && vp.containsScreenPoint(ev.x, ev.y)) {
                            draggingLeft = true
                            sendMsg(ClientMsg.PointerButton(Evdev.BTN_LEFT, pressed = true))
                        }
                        return true
                    }

                    val dx = ev.x - lastX
                    val dy = ev.y - lastY
                    val dtMs = (ev.eventTime - lastMoveTimeMs).coerceAtLeast(1L)

                    if (mode == InputMode.TRACKPAD) {
                        if (moved || draggingLeft) {
                            // DP-normalized laptop trackpad feel with gentle velocity curve.
                            val dxDp = dx / density
                            val dyDp = dy / density
                            val distDp = hypot(dxDp.toDouble(), dyDp.toDouble())
                            val velocityDpPerSec = (distDp / dtMs) * 1000.0
                            val gain = trackpadGain(velocityDpPerSec) / vp.zoom.toDouble()
                            cursorX = (cursorX + dxDp * gain)
                                .coerceIn(0.0, (vp.logicalWidth - 1.0).coerceAtLeast(0.0))
                            cursorY = (cursorY + dyDp * gain)
                                .coerceIn(0.0, (vp.logicalHeight - 1.0).coerceAtLeast(0.0))
                            sendMsg(ClientMsg.PointerMotion(cursorX, cursorY))
                            if (vp.zoom > 1.02f) {
                                keepCursorInView(vp)
                            }
                            syncCursorOverlay()
                        }
                    } else if (moved) {
                        if (vp.containsScreenPoint(ev.x, ev.y) || draggingLeft) {
                            val (lx, ly) = vp.screenToLogical(ev.x, ev.y)
                            cursorX = lx
                            cursorY = ly
                            sendMsg(ClientMsg.PointerMotion(lx, ly))
                            syncCursorOverlay()
                        }
                    }

                    lastX = ev.x
                    lastY = ev.y
                    lastMoveTimeMs = ev.eventTime
                } else if (ev.pointerCount == 2) {
                    val span = pointerSpan(ev)
                    val midX = (ev.getX(0) + ev.getX(1)) * 0.5f
                    val midY = (ev.getY(0) + ev.getY(1)) * 0.5f
                    val midDx = midX - prevMidX
                    val midDy = midY - prevMidY

                    if (twoFingerMode == TwoFingerGesture.UNDECIDED) {
                        val totalSpanDeltaDp = abs(span - startSpan) / density
                        val totalMidMoveDp = hypot((midX - startMidX).toDouble(), (midY - startMidY).toDouble()) / density
                        when {
                            totalSpanDeltaDp >= PINCH_START_DP -> {
                                twoFingerMode = TwoFingerGesture.PINCH_PAN
                                moved = true
                            }
                            totalMidMoveDp >= SCROLL_START_DP -> {
                                // In Direct Touch when zoomed in, 2-finger drag pans the viewport;
                                // otherwise 2-finger parallel drag performs smooth Wayland scrolling.
                                twoFingerMode = if (mode == InputMode.DIRECT_TOUCH && vp.zoom > 1.05f) {
                                    TwoFingerGesture.PINCH_PAN
                                } else {
                                    TwoFingerGesture.SCROLL
                                }
                                moved = true
                            }
                        }
                    }

                    when (twoFingerMode) {
                        TwoFingerGesture.PINCH_PAN -> {
                            if (prevSpan > 1f) {
                                val ratio = (span / prevSpan).coerceIn(0.5f, 2.0f)
                                val nextZoom = surfaceView.zoomAt(
                                    newZoom = vp.zoom * ratio,
                                    focusX = midX,
                                    focusY = midY,
                                    panDx = midDx,
                                    panDy = midDy,
                                )
                                if (abs(nextZoom - lastReportedZoom) >= 0.05f ||
                                    (nextZoom <= 1.01f && lastReportedZoom > 1.01f)
                                ) {
                                    lastReportedZoom = nextZoom
                                    onZoomChanged(nextZoom)
                                }
                            }
                        }
                        TwoFingerGesture.SCROLL -> {
                            // Natural two-finger smooth scrolling in logical px (matching Wayland finger axis).
                            val scrollY = (-midDy / density) * SCROLL_SENSITIVITY
                            val scrollX = (-midDx / density) * SCROLL_SENSITIVITY
                            if (abs(scrollY) > 0.2) {
                                sendMsg(
                                    ClientMsg.PointerAxis(
                                        axis = Axis.Vertical,
                                        value = scrollY,
                                        discrete = null,
                                        stop = false,
                                    )
                                )
                            }
                            if (abs(scrollX) > 0.2) {
                                sendMsg(
                                    ClientMsg.PointerAxis(
                                        axis = Axis.Horizontal,
                                        value = scrollX,
                                        discrete = null,
                                        stop = false,
                                    )
                                )
                            }
                        }
                        TwoFingerGesture.UNDECIDED -> Unit
                    }

                    prevSpan = span
                    prevMidX = midX
                    prevMidY = midY
                }
            }

            MotionEvent.ACTION_POINTER_UP -> {
                if (twoFingerMode == TwoFingerGesture.SCROLL && ev.pointerCount <= 2) {
                    sendMsg(ClientMsg.PointerAxis(Axis.Vertical, 0.0, null, stop = true))
                    sendMsg(ClientMsg.PointerAxis(Axis.Horizontal, 0.0, null, stop = true))
                }
                // Re-anchor remaining finger so lifting 1 of 2 fingers never jumps the cursor.
                if (ev.pointerCount == 2) {
                    val keepIdx = if (ev.actionIndex == 0) 1 else 0
                    lastX = ev.getX(keepIdx)
                    lastY = ev.getY(keepIdx)
                    lastMoveTimeMs = ev.eventTime
                }
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                cancelLongPress()
                if (twoFingerMode == TwoFingerGesture.SCROLL) {
                    sendMsg(ClientMsg.PointerAxis(Axis.Vertical, 0.0, null, stop = true))
                    sendMsg(ClientMsg.PointerAxis(Axis.Horizontal, 0.0, null, stop = true))
                }
                if (draggingLeft) {
                    draggingLeft = false
                    sendMsg(ClientMsg.PointerButton(Evdev.BTN_LEFT, pressed = false))
                } else if (ev.actionMasked == MotionEvent.ACTION_UP &&
                    !moved &&
                    twoFingerMode == TwoFingerGesture.UNDECIDED
                ) {
                    val elapsed = ev.eventTime - downTimeMs
                    if (elapsed < TAP_TIMEOUT_MS) {
                        when (maxPointers) {
                            1 -> {
                                if (mode == InputMode.TRACKPAD || vp.containsScreenPoint(downX, downY)) {
                                    clickButton(Evdev.BTN_LEFT)
                                }
                            }
                            2 -> clickButton(Evdev.BTN_RIGHT)
                            3 -> clickButton(Evdev.BTN_MIDDLE)
                        }
                    }
                }
                twoFingerMode = TwoFingerGesture.UNDECIDED
                maxPointers = 0
                activePointerInteraction = false
            }
        }
        return true
    }

    fun clickButton(button: Int) {
        sendMsg(ClientMsg.PointerButton(button, pressed = true))
        sendMsg(ClientMsg.PointerButton(button, pressed = false))
    }

    private fun scheduleTrackpadLongPressDrag() {
        val r = Runnable {
            draggingLeft = true
            moved = true
            surfaceView.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            sendMsg(ClientMsg.PointerButton(Evdev.BTN_LEFT, pressed = true))
        }
        longPressRunnable = r
        handler.postDelayed(r, TRACKPAD_DRAG_HOLD_MS)
    }

    private fun scheduleDirectRightClick(lx: Double, ly: Double) {
        val r = Runnable {
            moved = true
            surfaceView.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            sendMsg(ClientMsg.PointerMotion(lx, ly))
            clickButton(Evdev.BTN_RIGHT)
        }
        longPressRunnable = r
        handler.postDelayed(r, DIRECT_RIGHT_CLICK_HOLD_MS)
    }

    private fun cancelLongPress() {
        longPressRunnable?.let { handler.removeCallbacks(it) }
        longPressRunnable = null
    }

    /** Keep the trackpad cursor comfortably on-screen while zoomed in. */
    private fun keepCursorInView(vp: com.omarchy.gliff.video.ViewportTransform) {
        val (sx, sy) = vp.logicalToScreen(cursorX, cursorY)
        val marginX = vp.surfaceWidth * 0.08f
        val marginY = vp.usableHeight * 0.08f
        val minY = vp.topInsetPx + marginY
        val maxY = vp.topInsetPx + vp.usableHeight - marginY
        var panDx = 0f
        var panDy = 0f
        if (sx < marginX) panDx = marginX - sx
        else if (sx > vp.surfaceWidth - marginX) panDx = (vp.surfaceWidth - marginX) - sx
        if (sy < minY) panDy = minY - sy
        else if (sy > maxY) panDy = maxY - sy
        if (panDx != 0f || panDy != 0f) {
            surfaceView.setZoomPan(vp.zoom, vp.panX + panDx, vp.panY + panDy)
        }
    }

    private fun syncCursorOverlay() {
        val showOverlay = !lastInputWasPointerDevice && mode == InputMode.TRACKPAD && !isHeadless
        // Avoid UI-thread lock contention and redundant GL redraws when overlay stays hidden.
        if (!showOverlay && !overlayCurrentlyVisible) return
        overlayCurrentlyVisible = showOverlay
        surfaceView.updateCursorPosition(
            logicalX = cursorX,
            logicalY = cursorY,
            visible = showOverlay,
            fallback = !hasServerCursorShape,
        )
    }

    private fun isPointerDevice(ev: MotionEvent): Boolean {
        if (ev.isFromSource(InputDevice.SOURCE_MOUSE) ||
            ev.isFromSource(InputDevice.SOURCE_MOUSE_RELATIVE) ||
            ev.isFromSource(InputDevice.SOURCE_STYLUS)
        ) {
            return true
        }
        if (ev.pointerCount > 0) {
            val tool = ev.getToolType(0)
            if (tool == MotionEvent.TOOL_TYPE_MOUSE || tool == MotionEvent.TOOL_TYPE_STYLUS) {
                return true
            }
        }
        return false
    }

    private fun pointerSpan(ev: MotionEvent): Float {
        val dx = ev.getX(0) - ev.getX(1)
        val dy = ev.getY(0) - ev.getY(1)
        return hypot(dx.toDouble(), dy.toDouble()).toFloat()
    }

    companion object {
        private const val TAP_TIMEOUT_MS = 280L
        private const val TRACKPAD_DRAG_HOLD_MS = 320L
        private const val DIRECT_RIGHT_CLICK_HOLD_MS = 450L
        private const val PINCH_START_DP = 26.0
        private const val SCROLL_START_DP = 10.0
        private const val SCROLL_SENSITIVITY = 1.35

        /** Smooth laptop-style pointer gain (logical px per physical dp moved). */
        internal fun trackpadGain(velocityDpPerSec: Double): Double {
            // Precision at low speed (~1.05x), accelerates smoothly up to ~2.6x on fast flicks.
            val boost = ((velocityDpPerSec - 80.0) / 450.0).coerceIn(0.0, 1.55)
            return 1.05 + boost
        }
    }
}
