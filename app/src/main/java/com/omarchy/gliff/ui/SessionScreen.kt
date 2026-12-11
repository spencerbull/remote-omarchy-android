package com.omarchy.gliff.ui

import android.annotation.SuppressLint
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.KeyboardHide
import androidx.compose.material.icons.filled.Mouse
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.filled.ZoomOutMap
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.omarchy.gliff.input.Evdev
import com.omarchy.gliff.input.InputMode
import com.omarchy.gliff.input.KeySender
import com.omarchy.gliff.input.SoftKeyboardInputView
import com.omarchy.gliff.input.StickyModifiers
import com.omarchy.gliff.input.TouchController
import com.omarchy.gliff.protocol.ClientMsg
import com.omarchy.gliff.session.GliffSession
import com.omarchy.gliff.session.SessionState
import com.omarchy.gliff.session.SessionStats
import com.omarchy.gliff.transport.HostProfile
import com.omarchy.gliff.video.Avc444SurfaceView

@SuppressLint("ClickableViewAccessibility")
@Composable
fun SessionScreen(
    profile: HostProfile,
    session: GliffSession,
    surfaceView: Avc444SurfaceView,
    touchController: TouchController,
    keySender: KeySender,
    stickyModifiers: StickyModifiers,
    onStickyModifiersChange: (StickyModifiers) -> Unit,
    zoomLevel: Float,
    displayScaleOverride: Float?,
    onCycleDisplayScale: () -> Unit,
    activeThemeName: String,
    isFollowingRemoteTheme: Boolean,
    onOpenThemes: () -> Unit,
    onResetZoom: () -> Unit,
    onReconnect: () -> Unit,
    onDisconnect: () -> Unit,
) {
    val palette = LocalOmarchyPalette.current
    val localDensity = LocalDensity.current
    val state by session.state.collectAsState()

    BackHandler(onBack = onDisconnect)

    var hudExpanded by remember { mutableStateOf(false) }
    var inputMode by remember { mutableStateOf(touchController.mode) }
    var keyboardBarVisible by remember { mutableStateOf(false) }
    var softImeOpen by remember { mutableStateOf(false) }
    var showShortcutsRow by remember { mutableStateOf(false) }
    var keyboardInputView by remember { mutableStateOf<SoftKeyboardInputView?>(null) }

    // Pixel-exact root / HUD / accessory bar measurements so the remote screen scales down
    // cleanly into the open region between the top HUD pill and the keyboard + accessory bar.
    var rootHeightPx by remember { mutableIntStateOf(0) }
    var hudBottomPx by remember { mutableIntStateOf(0) }
    var accessoryBarTopPx by remember { mutableIntStateOf(0) }
    var lastImeBottomPx by remember { mutableIntStateOf(0) }

    val imeBottomPx = WindowInsets.ime.getBottom(localDensity)
    val barInsetPx = if (keyboardBarVisible && rootHeightPx > 0 && accessoryBarTopPx in 1..rootHeightPx) {
        (rootHeightPx - accessoryBarTopPx).coerceAtLeast(0)
    } else {
        0
    }
    val effectiveBottomInsetPx = maxOf(imeBottomPx, barInsetPx)
    val hudGapPx = with(localDensity) { 6.dp.roundToPx() }
    val effectiveTopInsetPx = if (effectiveBottomInsetPx > 0 && hudBottomPx > 0) {
        hudBottomPx + hudGapPx
    } else {
        0
    }

    // Keep softImeOpen in sync if user dismisses Gboard via the system keyboard-down button.
    LaunchedEffect(imeBottomPx) {
        if (lastImeBottomPx > 0 && imeBottomPx == 0 && softImeOpen) {
            softImeOpen = false
        }
        lastImeBottomPx = imeBottomPx
    }

    fun openSoftKeyboard() {
        hudExpanded = false
        keyboardBarVisible = true
        softImeOpen = true
        showShortcutsRow = false
        keyboardInputView?.showKeyboard()
    }

    fun hideSoftKeyboardOnly() {
        softImeOpen = false
        keyboardInputView?.hideKeyboard()
    }

    fun closeKeyboardBar() {
        keyboardBarVisible = false
        softImeOpen = false
        showShortcutsRow = false
        accessoryBarTopPx = 0
        keyboardInputView?.hideKeyboard()
    }

    // Keep TouchController synced with Compose state
    LaunchedEffect(inputMode) {
        touchController.mode = inputMode
    }

    // Scale & center the remote desktop cleanly in the open area between HUD and keyboard/bar.
    LaunchedEffect(effectiveTopInsetPx, effectiveBottomInsetPx) {
        surfaceView.setViewportInsets(effectiveTopInsetPx, effectiveBottomInsetPx)
    }

    var lastKnownSurfaceW by remember { mutableIntStateOf(0) }
    val latestImeBottomPx by rememberUpdatedState(imeBottomPx)

    DisposableEffect(surfaceView, session) {
        val layoutListener = View.OnLayoutChangeListener { v, l, t, r, b, _, _, _, _ ->
            val w = r - l
            val h = b - t
            if (w > 0 && h > 0) {
                // Ignore height-only shrinks while soft IME is open so opening Gboard never
                // triggers a Hyprland output resize + H.264 decoder rebuild.
                if (latestImeBottomPx > 0 && lastKnownSurfaceW > 0 && w == lastKnownSurfaceW) {
                    return@OnLayoutChangeListener
                }
                lastKnownSurfaceW = w
                session.onSurfaceResized(w, h, v.resources.displayMetrics.density)
            }
        }
        surfaceView.addOnLayoutChangeListener(layoutListener)
        surfaceView.onResume()
        onDispose {
            surfaceView.removeOnLayoutChangeListener(layoutListener)
            surfaceView.setViewportInsets(0, 0)
            surfaceView.onPause()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.bg)
            .onGloballyPositioned { coords ->
                rootHeightPx = coords.size.height
            },
    ) {
        // Native OpenGL ES 3.0 AVC444 video surface + invisible IME input view
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                val container = FrameLayout(ctx)
                (surfaceView.parent as? ViewGroup)?.removeView(surfaceView)
                surfaceView.setOnTouchListener { _, ev ->
                    touchController.onTouchEvent(ev)
                }
                surfaceView.setOnHoverListener { _, ev ->
                    touchController.onHoverEvent(ev)
                }
                surfaceView.setOnGenericMotionListener { _, ev ->
                    touchController.onGenericMotionEvent(ev)
                }
                val imeView = SoftKeyboardInputView(ctx, keySender)
                keyboardInputView = imeView
                container.addView(
                    surfaceView,
                    FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT,
                    ),
                )
                container.addView(
                    imeView,
                    FrameLayout.LayoutParams(1, 1),
                )
                container
            },
        )

        // Top collapsible HUD overlay
        val connectedStats = (state as? SessionState.Connected)?.stats
        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = 8.dp, start = 10.dp, end = 10.dp)
                .onGloballyPositioned { coords ->
                    hudBottomPx = (coords.positionInRoot().y + coords.size.height).toInt()
                },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (!hudExpanded) {
                CollapsedHudPill(
                    hostTitle = profile.displayTitle,
                    stats = connectedStats,
                    zoom = zoomLevel,
                    onExpand = { hudExpanded = true },
                )
            } else {
                ExpandedHudBar(
                    hostTitle = profile.displayTitle,
                    stats = connectedStats,
                    inputMode = inputMode,
                    zoom = zoomLevel,
                    displayScaleOverride = displayScaleOverride,
                    keyboardVisible = keyboardBarVisible,
                    activeThemeName = activeThemeName,
                    isFollowingRemoteTheme = isFollowingRemoteTheme,
                    onCollapse = { hudExpanded = false },
                    onToggleInputMode = {
                        inputMode = if (inputMode == InputMode.TRACKPAD) {
                            InputMode.DIRECT_TOUCH
                        } else {
                            InputMode.TRACKPAD
                        }
                    },
                    onCycleDisplayScale = onCycleDisplayScale,
                    onOpenThemes = onOpenThemes,
                    onResetZoom = onResetZoom,
                    onToggleKeyboard = {
                        if (keyboardBarVisible) {
                            closeKeyboardBar()
                        } else {
                            openSoftKeyboard()
                        }
                    },
                    onSyncClipboard = {
                        session.clipboard.pushLocalClipboardIfChanged(silent = false)
                    },
                    onRequestKeyframe = {
                        session.send(ClientMsg.RequestKeyframe)
                    },
                    onDisconnect = onDisconnect,
                )
            }
        }

        // Always-reachable 1-tap floating buttons (bottom-right) for Omarchy bar & soft keyboard
        if (!keyboardBarVisible && connectedStats != null) {
            val fabShape = RoundedCornerShape(OmarchyRadii.Card)
            Row(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .navigationBarsPadding()
                    .padding(end = 14.dp, bottom = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Surface(
                    shape = fabShape,
                    color = palette.surface.copy(alpha = 0.92f),
                    border = BorderStroke(1.dp, palette.borderStrong),
                    modifier = Modifier
                        .clip(fabShape)
                        .clickable {
                            keyboardBarVisible = true
                            softImeOpen = false
                            showShortcutsRow = true
                        },
                ) {
                    Box(modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp)) {
                        Icon(
                            Icons.Default.GridView,
                            contentDescription = "Open Hotkeys",
                            tint = palette.cyan,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
                Surface(
                    shape = fabShape,
                    color = palette.accent.copy(alpha = 0.95f),
                    border = BorderStroke(1.dp, palette.accent),
                    modifier = Modifier
                        .clip(fabShape)
                        .clickable { openSoftKeyboard() },
                ) {
                    Box(modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp)) {
                        Icon(
                            Icons.Default.Keyboard,
                            contentDescription = "Open Keyboard",
                            tint = palette.onAccent,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
        }

        // Bottom Hyprland / Omarchy accessory bar (sticks above IME when open)
        if (keyboardBarVisible) {
            HyprlandAccessoryBar(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .imePadding()
                    .onGloballyPositioned { coords ->
                        accessoryBarTopPx = coords.positionInRoot().y.toInt()
                    },
                sticky = stickyModifiers,
                softImeOpen = softImeOpen,
                showShortcutsRow = showShortcutsRow,
                onToggleShortcutsRow = { showShortcutsRow = !showShortcutsRow },
                onStickyChange = onStickyModifiersChange,
                onTapEvdev = { code, extraMods ->
                    keySender.tapEvdev(code, extraMods)
                },
                onToggleSoftKeyboard = {
                    if (softImeOpen) hideSoftKeyboardOnly() else openSoftKeyboard()
                },
                onHideBar = { closeKeyboardBar() },
            )
        }

        // Connecting / Reconnecting / Error overlays
        when (val s = state) {
            is SessionState.Connecting -> StatusOverlay(
                title = profile.displayTitle,
                subtitle = s.detail,
                isError = false,
                showSpinner = true,
                onRetry = null,
                onBack = onDisconnect,
            )
            is SessionState.Reconnecting -> StatusOverlay(
                title = "Reconnecting (attempt ${s.attempt})",
                subtitle = s.reason,
                isError = false,
                showSpinner = true,
                onRetry = onReconnect,
                onBack = onDisconnect,
            )
            is SessionState.Error -> StatusOverlay(
                title = "Connection Failed",
                subtitle = s.message,
                isError = true,
                showSpinner = false,
                onRetry = onReconnect,
                onBack = onDisconnect,
            )
            else -> Unit
        }
    }
}

@Composable
private fun CollapsedHudPill(
    hostTitle: String,
    stats: SessionStats?,
    zoom: Float,
    onExpand: () -> Unit,
) {
    val palette = LocalOmarchyPalette.current
    val shape = RoundedCornerShape(OmarchyRadii.Card)

    Surface(
        shape = shape,
        color = palette.surface.copy(alpha = 0.88f),
        border = BorderStroke(1.dp, palette.borderStrong),
        modifier = Modifier
            .clip(shape)
            .clickable(onClick = onExpand),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .background(
                        color = if (stats != null) palette.green else palette.amber,
                        shape = RoundedCornerShape(1.5.dp),
                    ),
            )
            val summary = if (stats != null) {
                buildString {
                    append("${stats.fps.toInt()}fps")
                    append(" · ")
                    append(stats.chroma.label)
                    if (stats.mbit > 0.05f) {
                        append(" · %.1fMb".format(stats.mbit))
                    }
                    if (stats.rttMs > 0) {
                        append(" · ${stats.rttMs}ms")
                    }
                    if (zoom > 1.05f) {
                        append(" · %.1fx".format(zoom))
                    }
                }
            } else {
                hostTitle
            }
            Text(
                text = summary,
                style = MaterialTheme.typography.labelSmall,
                color = palette.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Icon(
                Icons.Default.ExpandMore,
                contentDescription = "Expand HUD",
                tint = palette.textSecondary,
                modifier = Modifier.size(15.dp),
            )
        }
    }
}

@Composable
private fun ExpandedHudBar(
    hostTitle: String,
    stats: SessionStats?,
    inputMode: InputMode,
    zoom: Float,
    displayScaleOverride: Float?,
    keyboardVisible: Boolean,
    activeThemeName: String,
    isFollowingRemoteTheme: Boolean,
    onCollapse: () -> Unit,
    onToggleInputMode: () -> Unit,
    onCycleDisplayScale: () -> Unit,
    onOpenThemes: () -> Unit,
    onResetZoom: () -> Unit,
    onToggleKeyboard: () -> Unit,
    onSyncClipboard: () -> Unit,
    onRequestKeyframe: () -> Unit,
    onDisconnect: () -> Unit,
) {
    val palette = LocalOmarchyPalette.current

    Surface(
        shape = RoundedCornerShape(OmarchyRadii.Card),
        color = palette.surface.copy(alpha = 0.96f),
        border = BorderStroke(1.dp, palette.borderStrong),
    ) {
        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                IconButton(onClick = onDisconnect, modifier = Modifier.size(32.dp)) {
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Disconnect",
                        tint = palette.red,
                        modifier = Modifier.size(18.dp),
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = hostTitle,
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                            color = palette.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (activeThemeName.isNotBlank()) {
                            Box(
                                modifier = Modifier
                                    .background(
                                        palette.surfaceElevated,
                                        RoundedCornerShape(OmarchyRadii.Sharp),
                                    )
                                    .border(
                                        1.dp,
                                        if (isFollowingRemoteTheme) palette.green.copy(alpha = 0.55f) else palette.border,
                                        RoundedCornerShape(OmarchyRadii.Sharp),
                                    )
                                    .padding(horizontal = 5.dp, vertical = 1.dp),
                            ) {
                                Text(
                                    text = activeThemeName,
                                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.5.sp),
                                    color = if (isFollowingRemoteTheme) palette.green else palette.textSecondary,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                    if (stats != null) {
                        val scaleStr = formatScale(stats.scaleMilli / 1000f)
                        Text(
                            text = "${stats.logicalWidth}x${stats.logicalHeight} @ $scaleStr · ${stats.chroma.label} · ${stats.tierLabel} · ${"%.1f".format(stats.fps)}fps · ${"%.1f".format(stats.mbit)}Mb/s",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                IconButton(onClick = onCollapse, modifier = Modifier.size(32.dp)) {
                    Icon(
                        Icons.Default.ExpandLess,
                        contentDescription = "Collapse HUD",
                        tint = palette.textSecondary,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }

            Spacer(Modifier.height(6.dp))
            HorizontalDivider(thickness = 1.dp, color = palette.border)
            Spacer(Modifier.height(6.dp))

            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                HudActionChip(
                    icon = if (inputMode == InputMode.TRACKPAD) Icons.Default.Mouse else Icons.Default.TouchApp,
                    label = if (inputMode == InputMode.TRACKPAD) "Trackpad" else "Touch",
                    active = true,
                    onClick = onToggleInputMode,
                )
                if (stats == null || stats.headless) {
                    val scaleLabel = if (displayScaleOverride == null) {
                        val cur = stats?.let { formatScale(it.scaleMilli / 1000f) }
                        if (cur != null) "Auto ($cur)" else "Scale Auto"
                    } else {
                        "Scale ${formatScale(displayScaleOverride)}"
                    }
                    HudActionChip(
                        icon = Icons.Default.AspectRatio,
                        label = scaleLabel,
                        active = displayScaleOverride != null,
                        onClick = onCycleDisplayScale,
                    )
                }
                HudActionChip(
                    icon = Icons.Default.Keyboard,
                    label = "Keys",
                    active = keyboardVisible,
                    onClick = onToggleKeyboard,
                )
                HudActionChip(
                    icon = Icons.Default.Palette,
                    label = "Theme",
                    active = isFollowingRemoteTheme,
                    onClick = onOpenThemes,
                )
                HudActionChip(
                    icon = Icons.Default.ContentPaste,
                    label = "Send Clip",
                    active = false,
                    onClick = onSyncClipboard,
                )
                if (zoom > 1.05f) {
                    HudActionChip(
                        icon = Icons.Default.ZoomOutMap,
                        label = "%.1fx".format(zoom),
                        active = true,
                        onClick = onResetZoom,
                    )
                }
                HudActionChip(
                    icon = Icons.Default.Refresh,
                    label = "Keyframe",
                    active = false,
                    onClick = onRequestKeyframe,
                )
            }

            Spacer(Modifier.height(5.dp))
            Text(
                text = if (inputMode == InputMode.TRACKPAD) {
                    "Tap click · 2-tap right · Hold drag · 2-finger scroll/zoom"
                } else {
                    "Tap click · Drag · Hold right-click · 2-finger scroll/zoom"
                },
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                color = palette.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private fun formatScale(scale: Float): String {
    val rounded = kotlin.math.round(scale * 100f) / 100f
    return when {
        kotlin.math.abs(rounded - kotlin.math.round(rounded)) < 0.01f -> "${rounded.toInt()}.0x"
        kotlin.math.abs(rounded * 10f - kotlin.math.round(rounded * 10f)) < 0.01f -> "%.1fx".format(rounded)
        else -> "%.2fx".format(rounded)
    }
}

@Composable
private fun HudActionChip(
    icon: ImageVector,
    label: String,
    active: Boolean,
    onClick: () -> Unit,
) {
    val palette = LocalOmarchyPalette.current
    val shape = RoundedCornerShape(OmarchyRadii.Sharp)
    val fillAlpha = if (palette.isLight) 0.16f else 0.2f

    Surface(
        shape = shape,
        color = if (active) palette.accent.copy(alpha = fillAlpha) else palette.surfaceElevated,
        border = BorderStroke(1.dp, if (active) palette.accent else palette.border),
        modifier = Modifier
            .clip(shape)
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Icon(
                icon,
                contentDescription = label,
                tint = if (active) palette.accent else palette.textPrimary,
                modifier = Modifier.size(14.dp),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                ),
                color = palette.textPrimary,
            )
        }
    }
}

private enum class ShortcutTab(val label: String) {
    OMARCHY("Omarchy"),
    WINDOWS("Win"),
    WORKSPACES("WS"),
    TERMINAL("Term"),
}

@Composable
private fun HyprlandAccessoryBar(
    modifier: Modifier = Modifier,
    sticky: StickyModifiers,
    softImeOpen: Boolean,
    showShortcutsRow: Boolean,
    onToggleShortcutsRow: () -> Unit,
    onStickyChange: (StickyModifiers) -> Unit,
    onTapEvdev: (Int, StickyModifiers) -> Unit,
    onToggleSoftKeyboard: () -> Unit,
    onHideBar: () -> Unit,
) {
    val palette = LocalOmarchyPalette.current
    var activeTab by remember { mutableStateOf(ShortcutTab.OMARCHY) }

    Surface(
        modifier = modifier.fillMaxWidth(),
        color = palette.surface.copy(alpha = 0.97f),
        border = BorderStroke(1.dp, palette.borderStrong),
    ) {
        Column(modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)) {
            // Row 1: Scrollable modifiers & editing keys on left; arrows + Enter + Super + bar controls on right
            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val pinArrowsRight = maxWidth >= 560.dp
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        KeyCap("CTRL", active = sticky.ctrl) {
                            onStickyChange(sticky.copy(ctrl = !sticky.ctrl))
                        }
                        KeyCap("ALT", active = sticky.alt) {
                            onStickyChange(sticky.copy(alt = !sticky.alt))
                        }
                        KeyCap("SHIFT", active = sticky.shift) {
                            onStickyChange(sticky.copy(shift = !sticky.shift))
                        }
                        KeyCap("ESC") { onTapEvdev(Evdev.KEY_ESC, StickyModifiers()) }
                        KeyCap("TAB") { onTapEvdev(Evdev.KEY_TAB, StickyModifiers()) }
                        KeyCap("HOME") { onTapEvdev(Evdev.KEY_HOME, StickyModifiers()) }
                        KeyCap("END") { onTapEvdev(Evdev.KEY_END, StickyModifiers()) }
                        KeyCap("PGUP") { onTapEvdev(Evdev.KEY_PAGEUP, StickyModifiers()) }
                        KeyCap("PGDN") { onTapEvdev(Evdev.KEY_PAGEDOWN, StickyModifiers()) }
                        KeyCap("DEL") { onTapEvdev(Evdev.KEY_DELETE, StickyModifiers()) }
                        if (!pinArrowsRight) {
                            KeyCap("←") { onTapEvdev(Evdev.KEY_LEFT, StickyModifiers()) }
                            KeyCap("↓") { onTapEvdev(Evdev.KEY_DOWN, StickyModifiers()) }
                            KeyCap("↑") { onTapEvdev(Evdev.KEY_UP, StickyModifiers()) }
                            KeyCap("→") { onTapEvdev(Evdev.KEY_RIGHT, StickyModifiers()) }
                        }
                    }
                    Spacer(Modifier.width(6.dp))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (pinArrowsRight) {
                            KeyCap("←") { onTapEvdev(Evdev.KEY_LEFT, StickyModifiers()) }
                            KeyCap("↓") { onTapEvdev(Evdev.KEY_DOWN, StickyModifiers()) }
                            KeyCap("↑") { onTapEvdev(Evdev.KEY_UP, StickyModifiers()) }
                            KeyCap("→") { onTapEvdev(Evdev.KEY_RIGHT, StickyModifiers()) }
                        }
                        KeyCap("ENTER ↵", accent = palette.accent, showAccentEdge = true) {
                            onTapEvdev(Evdev.KEY_ENTER, StickyModifiers())
                        }
                        KeyCap(
                            label = "SUPER",
                            active = sticky.superKey,
                            accent = palette.cyan,
                            showAccentEdge = true,
                        ) {
                            onStickyChange(sticky.copy(superKey = !sticky.superKey))
                        }
                        IconKeyCap(
                            icon = Icons.Default.GridView,
                            contentDescription = "Toggle Hotkeys",
                            active = showShortcutsRow,
                            accent = palette.cyan,
                            onClick = onToggleShortcutsRow,
                        )
                    }
                    IconButton(onClick = onToggleSoftKeyboard, modifier = Modifier.size(32.dp)) {
                        Icon(
                            if (softImeOpen) Icons.Default.KeyboardHide else Icons.Default.Keyboard,
                            contentDescription = if (softImeOpen) "Hide Soft Keyboard" else "Show Soft Keyboard",
                            tint = if (softImeOpen) palette.green else palette.textPrimary,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    IconButton(onClick = onHideBar, modifier = Modifier.size(30.dp)) {
                        Icon(
                            Icons.Default.Close,
                            contentDescription = "Close Bar",
                            tint = palette.textSecondary,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }

            if (showShortcutsRow) {
                Spacer(Modifier.height(6.dp))

                // Row 2: Categorized Omarchy Super shortcuts
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                ShortcutTab.entries.forEach { tab ->
                    val selected = activeTab == tab
                    val tabShape = RoundedCornerShape(OmarchyRadii.Sharp)
                    Surface(
                        shape = tabShape,
                        color = if (selected) palette.accent else Color.Transparent,
                        border = BorderStroke(
                            1.dp,
                            if (selected) palette.accent else palette.border,
                        ),
                        modifier = Modifier
                            .clip(tabShape)
                            .clickable { activeTab = tab },
                    ) {
                        Text(
                            text = tab.label,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            ),
                            color = if (selected) palette.onAccent else palette.textSecondary,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 5.dp),
                        )
                    }
                }

                Spacer(Modifier.width(2.dp))

                val superMod = StickyModifiers(superKey = true)
                val superShift = StickyModifiers(superKey = true, shift = true)
                val superAlt = StickyModifiers(superKey = true, alt = true)
                val superCtrl = StickyModifiers(superKey = true, ctrl = true)

                when (activeTab) {
                    ShortcutTab.OMARCHY -> {
                        KeyCap("⌘ Menu", accent = palette.cyan, showAccentEdge = true) {
                            onTapEvdev(Evdev.KEY_SPACE, superMod)
                        }
                        KeyCap("⌘ Apps") { onTapEvdev(Evdev.KEY_SPACE, superAlt) }
                        KeyCap("⌘ Term", accent = palette.accent, showAccentEdge = true) {
                            onTapEvdev(Evdev.KEY_ENTER, superMod)
                        }
                        KeyCap("⌘ Close", accent = palette.red, showAccentEdge = true) {
                            onTapEvdev(Evdev.KEY_W, superMod)
                        }
                        KeyCap("⌘ Browser") { onTapEvdev(Evdev.KEY_B, superShift) }
                        KeyCap("⌘ Files") { onTapEvdev(Evdev.KEY_F, superShift) }
                        KeyCap("⌘ Editor") { onTapEvdev(Evdev.KEY_N, superShift) }
                        KeyCap("⌘ Copy", accent = palette.green, showAccentEdge = true) {
                            onTapEvdev(Evdev.KEY_C, superMod)
                        }
                        KeyCap("⌘ Paste", accent = palette.green, showAccentEdge = true) {
                            onTapEvdev(Evdev.KEY_V, superMod)
                        }
                        KeyCap("⌘ Clip") { onTapEvdev(Evdev.KEY_V, superCtrl) }
                        KeyCap("⌘ Keys") { onTapEvdev(Evdev.KEY_K, superMod) }
                        KeyCap("⌘ Sys", accent = palette.amber, showAccentEdge = true) {
                            onTapEvdev(Evdev.KEY_ESC, superMod)
                        }
                    }
                    ShortcutTab.WINDOWS -> {
                        KeyCap("⌘ Close", accent = palette.red, showAccentEdge = true) {
                            onTapEvdev(Evdev.KEY_W, superMod)
                        }
                        KeyCap("⌘ Full") { onTapEvdev(Evdev.KEY_F, superMod) }
                        KeyCap("⌘ Float") { onTapEvdev(Evdev.KEY_T, superMod) }
                        KeyCap("⌘ Split") { onTapEvdev(Evdev.KEY_J, superMod) }
                        KeyCap("⌘ Quake") { onTapEvdev(Evdev.KEY_GRAVE, superMod) }
                        KeyCap("⌘ Scratch") { onTapEvdev(Evdev.KEY_S, superMod) }
                        KeyCap("⌘ PrevWS") { onTapEvdev(Evdev.KEY_TAB, superShift) }
                        KeyCap("⌘ NextWS") { onTapEvdev(Evdev.KEY_TAB, superMod) }
                        KeyCap("⌘←") { onTapEvdev(Evdev.KEY_LEFT, superMod) }
                        KeyCap("⌘↓") { onTapEvdev(Evdev.KEY_DOWN, superMod) }
                        KeyCap("⌘↑") { onTapEvdev(Evdev.KEY_UP, superMod) }
                        KeyCap("⌘→") { onTapEvdev(Evdev.KEY_RIGHT, superMod) }
                    }
                    ShortcutTab.WORKSPACES -> {
                        val wsKeys = listOf(
                            "1" to Evdev.KEY_1,
                            "2" to Evdev.KEY_2,
                            "3" to Evdev.KEY_3,
                            "4" to Evdev.KEY_4,
                            "5" to Evdev.KEY_5,
                            "6" to Evdev.KEY_6,
                            "7" to Evdev.KEY_7,
                            "8" to Evdev.KEY_8,
                            "9" to Evdev.KEY_9,
                            "10" to Evdev.KEY_0,
                        )
                        wsKeys.forEach { (label, code) ->
                            // Combines with sticky SHIFT -> SUPER+SHIFT+N moves active window!
                            val prefix = if (sticky.shift) "Move " else "WS "
                            KeyCap("$prefix$label", accent = palette.cyan, showAccentEdge = true) {
                                onTapEvdev(code, superMod)
                            }
                        }
                    }
                    ShortcutTab.TERMINAL -> {
                        val ctrl = StickyModifiers(ctrl = true)
                        KeyCap("C-c", accent = palette.red, showAccentEdge = true) {
                            onTapEvdev(Evdev.KEY_C, ctrl)
                        }
                        KeyCap("C-d") { onTapEvdev(Evdev.KEY_D, ctrl) }
                        KeyCap("C-z") { onTapEvdev(Evdev.KEY_Z, ctrl) }
                        KeyCap("C-l") { onTapEvdev(Evdev.KEY_L, ctrl) }
                        KeyCap("C-r") { onTapEvdev(Evdev.KEY_R, ctrl) }
                        KeyCap("C-a") { onTapEvdev(Evdev.KEY_A, ctrl) }
                        KeyCap("C-e") { onTapEvdev(Evdev.KEY_E, ctrl) }
                        KeyCap("C-w") { onTapEvdev(Evdev.KEY_W, ctrl) }
                        listOf(
                            "F1" to Evdev.KEY_F1,
                            "F2" to Evdev.KEY_F2,
                            "F3" to Evdev.KEY_F3,
                            "F4" to Evdev.KEY_F4,
                            "F5" to Evdev.KEY_F5,
                            "F6" to Evdev.KEY_F6,
                            "F7" to Evdev.KEY_F7,
                            "F8" to Evdev.KEY_F8,
                            "F9" to Evdev.KEY_F9,
                            "F10" to Evdev.KEY_F10,
                            "F11" to Evdev.KEY_F11,
                            "F12" to Evdev.KEY_F12,
                        ).forEach { (label, code) ->
                            KeyCap(label) { onTapEvdev(code, StickyModifiers()) }
                        }
                    }
                }
                }
            }
        }
    }
}

@Composable
private fun KeyCap(
    label: String,
    active: Boolean = false,
    accent: Color = LocalOmarchyPalette.current.accent,
    showAccentEdge: Boolean = false,
    onClick: () -> Unit,
) {
    val palette = LocalOmarchyPalette.current
    val shape = RoundedCornerShape(OmarchyRadii.Sharp)
    val activeText = remember(accent) {
        OmarchyRgb(
            (accent.red * 255f + 0.5f).toInt().coerceIn(0, 255),
            (accent.green * 255f + 0.5f).toInt().coerceIn(0, 255),
            (accent.blue * 255f + 0.5f).toInt().coerceIn(0, 255),
        ).contrastingForeground().toComposeColor()
    }
    val borderColor = when {
        active -> accent
        showAccentEdge -> accent.copy(alpha = if (palette.isLight) 0.55f else 0.50f)
        else -> palette.borderStrong
    }

    Surface(
        shape = shape,
        color = if (active) accent else palette.surfaceElevated,
        border = BorderStroke(1.dp, borderColor),
        modifier = Modifier
            .clip(shape)
            .clickable(onClick = onClick),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            if (showAccentEdge && !active) {
                Box(
                    modifier = Modifier
                        .size(5.dp)
                        .background(accent, RoundedCornerShape(1.dp)),
                )
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontFamily = FontFamily.Monospace,
                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                ),
                color = if (active) activeText else palette.textPrimary,
            )
        }
    }
}

@Composable
private fun IconKeyCap(
    icon: ImageVector,
    contentDescription: String,
    active: Boolean = false,
    accent: Color = LocalOmarchyPalette.current.accent,
    onClick: () -> Unit,
) {
    val palette = LocalOmarchyPalette.current
    val shape = RoundedCornerShape(OmarchyRadii.Sharp)
    val activeIconTint = remember(accent) {
        OmarchyRgb(
            (accent.red * 255f + 0.5f).toInt().coerceIn(0, 255),
            (accent.green * 255f + 0.5f).toInt().coerceIn(0, 255),
            (accent.blue * 255f + 0.5f).toInt().coerceIn(0, 255),
        ).contrastingForeground().toComposeColor()
    }

    Surface(
        shape = shape,
        color = if (active) accent else palette.surfaceElevated,
        border = BorderStroke(1.dp, if (active) accent else palette.borderStrong),
        modifier = Modifier
            .clip(shape)
            .clickable(onClick = onClick),
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = if (active) activeIconTint else accent,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

@Composable
private fun StatusOverlay(
    title: String,
    subtitle: String,
    isError: Boolean,
    showSpinner: Boolean,
    onRetry: (() -> Unit)?,
    onBack: () -> Unit,
) {
    val palette = LocalOmarchyPalette.current
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.bg.copy(alpha = 0.88f)),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            shape = RoundedCornerShape(OmarchyRadii.Dialog),
            color = palette.surface,
            border = BorderStroke(1.dp, if (isError) palette.red else palette.borderStrong),
            modifier = Modifier
                .padding(24.dp)
                .fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(22.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (showSpinner) {
                    Box(contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(
                            color = palette.accent,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(40.dp),
                        )
                        RemoteOmarchyLogoMark(
                            modifier = Modifier.size(18.dp),
                            frameColor = palette.textPrimary,
                            cursorColor = palette.accent,
                        )
                    }
                    Spacer(Modifier.height(14.dp))
                } else {
                    RemoteOmarchyLogoMark(
                        modifier = Modifier.size(24.dp),
                        frameColor = if (isError) palette.red else palette.textPrimary,
                        cursorColor = if (isError) palette.red else palette.accent,
                    )
                    Spacer(Modifier.height(12.dp))
                }
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = if (isError) palette.red else palette.textPrimary,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelMedium,
                    color = palette.textSecondary,
                )
                Spacer(Modifier.height(18.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(
                        onClick = onBack,
                        shape = RoundedCornerShape(OmarchyRadii.Sharp),
                        border = BorderStroke(1.dp, palette.borderStrong),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = palette.textPrimary),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                    ) {
                        Text("Back to Hosts", style = MaterialTheme.typography.labelLarge)
                    }
                    if (onRetry != null) {
                        Button(
                            onClick = onRetry,
                            shape = RoundedCornerShape(OmarchyRadii.Sharp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = palette.accent,
                                contentColor = palette.onAccent,
                            ),
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                        ) {
                            Text("Retry", style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
            }
        }
    }
}
