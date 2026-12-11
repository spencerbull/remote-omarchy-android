package com.omarchy.gliff

import android.content.Intent
import android.graphics.Color as AndroidColor
import android.os.Bundle
import android.view.KeyEvent
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.omarchy.gliff.input.KeySender
import com.omarchy.gliff.input.StickyModifiers
import com.omarchy.gliff.input.TouchController
import com.omarchy.gliff.session.GliffSession
import com.omarchy.gliff.transport.HostProfile
import com.omarchy.gliff.transport.HostStore
import com.omarchy.gliff.transport.SshKeyStore
import com.omarchy.gliff.transport.StoredSshKey
import com.omarchy.gliff.ui.GliffTheme
import com.omarchy.gliff.ui.HomeScreen
import com.omarchy.gliff.ui.OmarchyPalette
import com.omarchy.gliff.ui.OmarchyThemeSheet
import com.omarchy.gliff.ui.OmarchyThemes
import com.omarchy.gliff.ui.SessionScreen
import com.omarchy.gliff.ui.ThemePreferences
import com.omarchy.gliff.video.Avc444SurfaceView

class MainActivity : ComponentActivity() {

    private lateinit var hostStore: HostStore
    private lateinit var keyStore: SshKeyStore
    private lateinit var themePrefs: ThemePreferences
    private lateinit var surfaceView: Avc444SurfaceView
    private lateinit var session: GliffSession
    private lateinit var touchController: TouchController
    private lateinit var keySender: KeySender

    private var hosts by mutableStateOf<List<HostProfile>>(emptyList())
    private var sshKeys by mutableStateOf<List<StoredSshKey>>(emptyList())
    private var activeProfile by mutableStateOf<HostProfile?>(null)
    private var stickyModifiers by mutableStateOf(StickyModifiers())
    private var zoomLevel by mutableFloatStateOf(1f)
    private var displayScaleOverride by mutableStateOf<Float?>(null)
    private var followRemoteTheme by mutableStateOf(true)
    private var selectedPresetId by mutableStateOf(OmarchyThemes.DEFAULT_ID)
    private var showThemeSheet by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
        )

        hostStore = HostStore(applicationContext)
        keyStore = SshKeyStore(applicationContext)
        themePrefs = ThemePreferences(applicationContext)
        hosts = hostStore.loadAll()
        sshKeys = keyStore.listKeys()
        followRemoteTheme = themePrefs.isFollowRemoteEnabled()
        selectedPresetId = themePrefs.selectedPresetId()

        surfaceView = Avc444SurfaceView(this)
        session = GliffSession(
            context = applicationContext,
            keyStore = keyStore,
            onPicture = { pic -> surfaceView.submitFrame(pic) },
            onCursorShape = { shape ->
                surfaceView.updateCursorShape(shape)
                touchController.onRemoteCursorShapeReceived(shape.width > 0 && shape.height > 0)
            },
            onCursorPos = { x, y, visible ->
                touchController.onRemoteCursorPos(x, y, visible)
            },
            onHeadlessChanged = { headless ->
                touchController.isHeadless = headless
            },
            onToast = { text ->
                runOnUiThread {
                    Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
                }
            },
            onRemoteThemeChanged = { hostId, snapshot ->
                runOnUiThread {
                    hosts = hostStore.updateTheme(hostId, snapshot.name, snapshot.colorsToml)
                    val cur = activeProfile
                    if (cur != null && cur.id == hostId) {
                        activeProfile = cur.copy(
                            lastThemeName = snapshot.name,
                            lastColorsToml = snapshot.colorsToml,
                        )
                    }
                }
            },
        )
        touchController = TouchController(
            surfaceView = surfaceView,
            sendMsg = { msg -> session.send(msg) },
            onZoomChanged = { z -> runOnUiThread { zoomLevel = z } },
        )
        keySender = KeySender(
            sendMsg = { msg -> session.send(msg) },
            getSticky = { stickyModifiers },
            clearSticky = {
                runOnUiThread { stickyModifiers = StickyModifiers() }
            },
        )

        handleLaunchIntent(intent)

        setContent {
            val remoteThemeSnapshot by session.remoteTheme.collectAsState()
            val current = activeProfile

            val parsedRemotePalette = remember(remoteThemeSnapshot) {
                remoteThemeSnapshot?.let { snap ->
                    OmarchyPalette.fromColorsToml(
                        text = snap.colorsToml,
                        legacyLightMarker = snap.legacyLightMarker,
                        name = OmarchyThemes.formatThemeDisplayName(snap.name),
                    )
                }
            }

            val isFollowingLiveRemote = current != null && followRemoteTheme && parsedRemotePalette != null
            val activePalette = remember(current, followRemoteTheme, parsedRemotePalette, selectedPresetId) {
                if (current != null && followRemoteTheme && parsedRemotePalette != null) {
                    parsedRemotePalette
                } else {
                    OmarchyThemes.byId(selectedPresetId).palette
                }
            }

            // Keep OpenGL ES clear color synced with the active Omarchy theme's darkBackground
            LaunchedEffect(activePalette.darkBackground) {
                val clear = activePalette.darkBackground
                surfaceView.setClearColor(clear.r / 255f, clear.g / 255f, clear.b / 255f)
            }

            // Sync Android system bar icon appearance dynamically for Dark & Light Omarchy themes
            LaunchedEffect(activePalette.isLight) {
                val style = if (activePalette.isLight) {
                    SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
                } else {
                    SystemBarStyle.dark(AndroidColor.TRANSPARENT)
                }
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
            }

            GliffTheme(palette = activePalette) {
                if (current == null) {
                    HomeScreen(
                        hosts = hosts,
                        sshKeys = sshKeys,
                        keyStore = keyStore,
                        activePalette = activePalette,
                        onOpenThemes = { showThemeSheet = true },
                        onConnect = { connectTo(it) },
                        onSaveHost = { hosts = hostStore.upsert(it) },
                        onDeleteHost = { hosts = hostStore.delete(it) },
                        onKeysChanged = { sshKeys = keyStore.listKeys() },
                    )
                } else {
                    SessionScreen(
                        profile = current,
                        session = session,
                        surfaceView = surfaceView,
                        touchController = touchController,
                        keySender = keySender,
                        stickyModifiers = stickyModifiers,
                        onStickyModifiersChange = { stickyModifiers = it },
                        zoomLevel = zoomLevel,
                        displayScaleOverride = displayScaleOverride,
                        onCycleDisplayScale = {
                            val options = listOf<Float?>(null, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f)
                            val nextIdx = (options.indexOf(displayScaleOverride) + 1) % options.size
                            val next = options[nextIdx]
                            displayScaleOverride = next
                            session.setDisplayScale(next)
                            surfaceView.resetZoom()
                            zoomLevel = 1f
                        },
                        activeThemeName = activePalette.name,
                        isFollowingRemoteTheme = isFollowingLiveRemote,
                        onOpenThemes = { showThemeSheet = true },
                        onResetZoom = {
                            surfaceView.resetZoom()
                            zoomLevel = 1f
                        },
                        onReconnect = { connectTo(current) },
                        onDisconnect = { disconnectActive() },
                    )
                }

                if (showThemeSheet) {
                    OmarchyThemeSheet(
                        activePalette = activePalette,
                        selectedPresetId = selectedPresetId,
                        followRemoteTheme = followRemoteTheme,
                        isFollowingLiveRemote = isFollowingLiveRemote,
                        remoteThemeName = remoteThemeSnapshot?.name?.let {
                            OmarchyThemes.formatThemeDisplayName(it)
                        },
                        onToggleFollowRemote = { enabled ->
                            followRemoteTheme = enabled
                            themePrefs.setFollowRemoteEnabled(enabled)
                        },
                        onSelectPreset = { preset ->
                            selectedPresetId = preset.id
                            themePrefs.setSelectedPresetId(preset.id)
                            // If currently previewing a live remote theme mid-session, switch
                            // to manual preview so the chosen preset takes effect immediately.
                            if (isFollowingLiveRemote) {
                                followRemoteTheme = false
                                themePrefs.setFollowRemoteEnabled(false)
                            }
                        },
                        onDismiss = { showThemeSheet = false },
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleLaunchIntent(intent)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (activeProfile != null) {
            if (hasFocus) {
                setImmersiveMode(true)
                session.clipboard.pushLocalClipboardIfChanged(silent = true)
            } else {
                keySender.releaseAllHeld()
            }
        }
    }

    override fun onStart() {
        super.onStart()
        session.setBackgrounded(false)
        if (activeProfile != null) {
            surfaceView.onResume()
            session.clipboard.pushLocalClipboardIfChanged(silent = true)
        }
    }

    override fun onPause() {
        super.onPause()
        if (activeProfile != null) {
            keySender.releaseAllHeld()
        }
    }

    override fun onStop() {
        super.onStop()
        session.setBackgrounded(true)
        if (activeProfile != null) {
            surfaceView.onPause()
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (activeProfile != null && keySender.handleHardwareKey(event)) {
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onDestroy() {
        super.onDestroy()
        session.destroy()
    }

    private fun handleLaunchIntent(intent: Intent?) {
        val quick = intent?.getStringExtra("connect") ?: return
        val parsed = HostProfile.parseQuickAddress(quick) ?: return
        val existing = hosts.firstOrNull {
            it.transport == parsed.transport &&
                it.host == parsed.host &&
                it.port == parsed.port &&
                it.username == parsed.username
        }
        val target = existing ?: parsed.also { hosts = hostStore.upsert(it) }
        connectTo(target)
    }

    private fun connectTo(profile: HostProfile) {
        hosts = hostStore.markConnected(profile.id)
        activeProfile = profile
        stickyModifiers = StickyModifiers()
        setImmersiveMode(true)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val dm = resources.displayMetrics
        session.connect(profile, dm.widthPixels, dm.heightPixels, dm.density)
    }

    private fun disconnectActive() {
        keySender.releaseAllHeld()
        touchController.reset()
        surfaceView.resetZoom()
        surfaceView.setViewportInsets(0, 0)
        zoomLevel = 1f
        session.disconnect()
        activeProfile = null
        stickyModifiers = StickyModifiers()
        setImmersiveMode(false)
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    private fun setImmersiveMode(enabled: Boolean) {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        if (enabled) {
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            controller.show(WindowInsetsCompat.Type.systemBars())
        }
    }
}
