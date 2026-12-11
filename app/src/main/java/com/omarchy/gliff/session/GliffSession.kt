package com.omarchy.gliff.session

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.util.Log
import com.omarchy.gliff.clipboard.ClipboardBridge
import com.omarchy.gliff.protocol.ChromaMode
import com.omarchy.gliff.protocol.ClientCaps
import com.omarchy.gliff.protocol.ClientMsg
import com.omarchy.gliff.protocol.Codec
import com.omarchy.gliff.protocol.FramedReader
import com.omarchy.gliff.protocol.FramedWriter
import com.omarchy.gliff.protocol.GliffProtocol
import com.omarchy.gliff.protocol.ServerMsg
import com.omarchy.gliff.protocol.VideoPipeline
import com.omarchy.gliff.transport.GliffTransport
import com.omarchy.gliff.transport.HostProfile
import com.omarchy.gliff.transport.RemoteThemeSnapshot
import com.omarchy.gliff.transport.SshKeyStore
import com.omarchy.gliff.transport.SshTransport
import com.omarchy.gliff.transport.TcpTransport
import com.omarchy.gliff.transport.TransportMode
import com.omarchy.gliff.video.DecodedPicture
import com.omarchy.gliff.video.DualStreamDecoder
import com.omarchy.gliff.video.RemoteCursorShape
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.EOFException
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

sealed interface SessionState {
    data object Idle : SessionState
    data class Connecting(val detail: String) : SessionState
    data class Connected(val stats: SessionStats) : SessionState
    data class Reconnecting(val attempt: Int, val reason: String) : SessionState
    data class Error(val message: String, val fatal: Boolean = false) : SessionState
}

data class SessionStats(
    val hostTitle: String = "",
    val outputName: String = "",
    val headless: Boolean = false,
    val streamWidth: Int = 0,
    val streamHeight: Int = 0,
    val viewWidth: Int = 0,
    val viewHeight: Int = 0,
    val scaleMilli: Int = 1000,
    val fpsCap: Int = 60,
    val fps: Float = 0f,
    val mbit: Float = 0f,
    val decodeMs: Float = 0f,
    val chroma: ChromaMode = ChromaMode.Dual420,
    val serverPipeline: VideoPipeline? = null,
    val rttMs: Long = 0L,
) {
    val tierLabel: String
        get() = "${serverPipeline?.label ?: "?"}->HW"

    val logicalWidth: Int
        get() = if (scaleMilli > 0) ((streamWidth * 1000L) / scaleMilli).toInt() else streamWidth

    val logicalHeight: Int
        get() = if (scaleMilli > 0) ((streamHeight * 1000L) / scaleMilli).toInt() else streamHeight
}

/**
 * Full gliff client session engine:
 * - Connects over SSH (Tailscale/LAN) or Direct TCP
 * - Runs Hello/HelloAck/Ping-Pong/StreamConfig handshake
 * - Decodes Dual420 (AVC444 4:4:4) or Single420 H.264 streams via MediaCodec
 * - Sends immediate FrameAck for gliff-server's rate controller & quality ladder
 * - Handles headless Resize, remote CursorShape/CursorPos, and lazy chunked Clipboard
 * - Auto-reconnects on transient network drops
 */
class GliffSession(
    private val context: Context,
    private val keyStore: SshKeyStore,
    private val onPicture: (DecodedPicture) -> Unit,
    private val onCursorShape: (RemoteCursorShape) -> Unit,
    private val onCursorPos: (Double, Double, Boolean) -> Unit,
    private val onHeadlessChanged: (Boolean) -> Unit,
    private val onToast: (String) -> Unit,
    private val onRemoteThemeChanged: (hostId: String, snapshot: RemoteThemeSnapshot) -> Unit = { _, _ -> },
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _state = MutableStateFlow<SessionState>(SessionState.Idle)
    val state: StateFlow<SessionState> = _state.asStateFlow()

    private val _remoteTheme = MutableStateFlow<RemoteThemeSnapshot?>(null)
    val remoteTheme: StateFlow<RemoteThemeSnapshot?> = _remoteTheme.asStateFlow()

    /** Monotonic token incremented on every connect/disconnect to fence stale coroutines. */
    private val sessionGen = AtomicLong(0L)
    private val transportLock = Any()
    private val liveTransports = LinkedHashSet<GliffTransport>()
    private val reconnectWakeup = Channel<Unit>(Channel.CONFLATED)

    @Volatile
    private var activeOutbound: Channel<Pair<ClientMsg, ByteArray?>>? = null
    @Volatile
    private var isBackgrounded: Boolean = false
    private val needsKeyframeOnResume = AtomicBoolean(false)
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    private var runJob: Job? = null
    private var resizeDebounceJob: Job? = null
    @Volatile
    private var activeProfile: HostProfile? = null
    @Volatile
    private var isHeadlessSession: Boolean = false
    @Volatile
    private var lastSurfaceSize: Triple<Int, Int, Float>? = null
    @Volatile
    private var lastRawSurface: Triple<Int, Int, Float>? = null
    @Volatile
    private var scaleOverride: Float? = null

    val clipboard = ClipboardBridge(
        context = context,
        sendMsg = { msg, payload -> send(msg, payload) },
        onStatusToast = onToast,
    )

    fun connect(profile: HostProfile, surfaceWidth: Int, surfaceHeight: Int, density: Float) {
        disconnect()
        val gen = sessionGen.incrementAndGet()
        activeProfile = profile
        // Immediately preview the host's last known Omarchy theme before the live SSH fetch completes.
        if (profile.lastColorsToml.isNotBlank()) {
            _remoteTheme.value = RemoteThemeSnapshot(
                name = profile.lastThemeName,
                colorsToml = profile.lastColorsToml,
            )
        }
        if (surfaceWidth > 0 && surfaceHeight > 0) {
            lastRawSurface = Triple(surfaceWidth, surfaceHeight, density)
            lastSurfaceSize = computeTargetGeometry(surfaceWidth, surfaceHeight, density, scaleOverride)
        }
        clipboard.start()
        registerNetworkCallback()
        runJob = scope.launch {
            runWithReconnect(profile, gen)
        }
    }

    /**
     * Notify session when the Activity moves to background (`onStop`) or returns to foreground
     * (`onStart`). While backgrounded, video payloads are skipped without waking hardware
     * `MediaCodec` decoders and SSH theme polling pauses; on resume, a `Ping` + `RequestKeyframe`
     * restores a crisp frame and verifies socket liveness immediately.
     */
    fun setBackgrounded(backgrounded: Boolean) {
        val was = isBackgrounded
        isBackgrounded = backgrounded
        if (was && !backgrounded) {
            reconnectWakeup.trySend(Unit)
            if (_state.value is SessionState.Connected) {
                send(ClientMsg.Ping(System.currentTimeMillis()))
                if (needsKeyframeOnResume.compareAndSet(true, false)) {
                    send(ClientMsg.RequestKeyframe)
                }
            }
        }
    }

    fun disconnect() {
        sessionGen.incrementAndGet()
        unregisterNetworkCallback()
        resizeDebounceJob?.cancel()
        resizeDebounceJob = null
        runJob?.cancel()
        runJob = null
        needsKeyframeOnResume.set(false)
        // Best-effort Bye before closing the active session's channel and transports
        val prevOutbound = activeOutbound
        activeOutbound = null
        runCatching { prevOutbound?.trySend(ClientMsg.Bye to null) }
        runCatching { prevOutbound?.close() }
        closeAllLiveTransportsAsync()
        clipboard.stop()
        _remoteTheme.value = null
        _state.value = SessionState.Idle
    }

    fun send(msg: ClientMsg, payload: ByteArray? = null) {
        activeOutbound?.trySend(msg to payload)
    }

    /** Set a live display scale override (`null` = smart desktop Auto, else `1.0f`, `1.25f`, `1.5f`, `2.0f`). */
    fun setDisplayScale(override: Float?) {
        scaleOverride = override
        val raw = lastRawSurface ?: return
        resizeDebounceJob?.cancel()
        resizeDebounceJob = null
        applySurfaceGeometry(raw.first, raw.second, raw.third, forceSend = true)
    }

    fun onSurfaceResized(width: Int, height: Int, density: Float) {
        if (width <= 0 || height <= 0) return
        lastRawSurface = Triple(width, height, density)
        val triple = computeTargetGeometry(width, height, density, scaleOverride)
        if (triple == lastSurfaceSize) return
        if (_state.value !is SessionState.Connected) {
            lastSurfaceSize = triple
            return
        }
        // Debounce rapid foldable hinge / rotation / IME layout steps so we send one clean Resize.
        val expectedGen = sessionGen.get()
        resizeDebounceJob?.cancel()
        resizeDebounceJob = scope.launch {
            delay(RESIZE_DEBOUNCE_MS)
            if (expectedGen == sessionGen.get()) {
                applySurfaceGeometry(width, height, density, forceSend = false)
            }
        }
    }

    private fun applySurfaceGeometry(width: Int, height: Int, density: Float, forceSend: Boolean) {
        val triple = computeTargetGeometry(width, height, density, scaleOverride)
        if (!forceSend && triple == lastSurfaceSize) return
        lastSurfaceSize = triple
        if (_state.value is SessionState.Connected) {
            val scale = if (isHeadlessSession) triple.third else 1.0f
            send(ClientMsg.Resize(triple.first, triple.second, scale))
        }
    }

    fun destroy() {
        sessionGen.incrementAndGet()
        unregisterNetworkCallback()
        resizeDebounceJob?.cancel()
        resizeDebounceJob = null
        runJob?.cancel()
        runJob = null
        val prevOutbound = activeOutbound
        activeOutbound = null
        runCatching { prevOutbound?.close() }
        closeAllLiveTransportsSync()
        clipboard.stop()
        _remoteTheme.value = null
        _state.value = SessionState.Idle
        scope.cancel()
    }

    private fun registerNetworkCallback() {
        if (networkCallback != null) return
        runCatching {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return
            val cb = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    if (_state.value is SessionState.Reconnecting) {
                        reconnectWakeup.trySend(Unit)
                    }
                }
            }
            cm.registerDefaultNetworkCallback(cb)
            networkCallback = cb
        }
    }

    private fun unregisterNetworkCallback() {
        val cb = networkCallback ?: return
        networkCallback = null
        runCatching {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            cm?.unregisterNetworkCallback(cb)
        }
    }

    private fun closeAllLiveTransportsAsync() {
        val toClose = synchronized(transportLock) {
            liveTransports.toList().also { liveTransports.clear() }
        }
        if (toClose.isEmpty()) return
        scope.launch {
            for (t in toClose) {
                runCatching { t.close() }
            }
        }
    }

    private fun closeAllLiveTransportsSync() {
        val toClose = synchronized(transportLock) {
            liveTransports.toList().also { liveTransports.clear() }
        }
        for (t in toClose) {
            runCatching { t.close() }
        }
    }

    private fun isGenerationActive(gen: Long): Boolean = gen == sessionGen.get()

    private suspend fun runWithReconnect(profile: HostProfile, gen: Long) {
        var attempt = 0
        while (currentCoroutineContext().isActive && isGenerationActive(gen)) {
            attempt++
            if (isGenerationActive(gen)) {
                _state.value = if (attempt == 1) {
                    SessionState.Connecting("Connecting to ${profile.endpointSubtitle}...")
                } else {
                    SessionState.Reconnecting(attempt, "Reconnecting to ${profile.endpointSubtitle}...")
                }
            }

            var currentTransport: GliffTransport? = null
            try {
                runSingleSession(profile, gen) { t -> currentTransport = t }
                // Clean remote close
                if (!currentCoroutineContext().isActive || !isGenerationActive(gen)) break
                _state.value = SessionState.Reconnecting(attempt, "Session closed; reconnecting...")
            } catch (ce: CancellationException) {
                throw ce
            } catch (fatal: FatalSessionException) {
                if (isGenerationActive(gen)) {
                    _state.value = SessionState.Error(fatal.message ?: "Incompatible server", fatal = true)
                }
                return
            } catch (e: Exception) {
                if (!currentCoroutineContext().isActive || !isGenerationActive(gen)) break
                val stderr = currentTransport?.recentStderr().orEmpty()
                val detail = buildString {
                    append(e.message ?: e.javaClass.simpleName)
                    if (stderr.isNotBlank()) {
                        append("\n\nServer stderr:\n")
                        append(stderr.takeLast(600))
                    }
                }
                Log.w(TAG, "Session ended (attempt $attempt, gen=$gen): $detail", e)
                if (attempt >= 1 && isAuthOrConfigFailure(e, stderr)) {
                    if (isGenerationActive(gen)) {
                        _state.value = SessionState.Error(detail, fatal = true)
                    }
                    return
                }
                if (isGenerationActive(gen)) {
                    _state.value = SessionState.Reconnecting(attempt, detail)
                }
            } finally {
                currentTransport?.let { t ->
                    synchronized(transportLock) { liveTransports.remove(t) }
                    runCatching { t.close() }
                }
            }

            val backoffMs = minOf(1000L * (1L shl minOf(attempt - 1, 3)), 8000L)
            // Wake immediately if Android reports network recovery or user returns to foreground.
            withTimeoutOrNull(backoffMs) {
                reconnectWakeup.receive()
            }
        }
    }

    private suspend fun runSingleSession(
        profile: HostProfile,
        gen: Long,
        onTransportCreated: (GliffTransport) -> Unit,
    ) {
        if (!currentCoroutineContext().isActive || !isGenerationActive(gen)) return

        val transport: GliffTransport = when (profile.transport) {
            TransportMode.SSH -> SshTransport.connect(profile, keyStore)
            TransportMode.TCP -> TcpTransport.connect(profile.host.trim(), profile.port)
        }

        // Fence immediately if disconnect()/connect() superseded us while connect() was in flight.
        val registered = synchronized(transportLock) {
            if (isGenerationActive(gen)) {
                liveTransports.add(transport)
                true
            } else {
                false
            }
        }
        if (!registered) {
            Log.i(TAG, "Closing superseded transport immediately (gen=$gen)")
            runCatching { transport.close() }
            return
        }
        onTransportCreated(transport)

        val reader = FramedReader(transport.input)
        val writer = FramedWriter(transport.output)

        val desiredSize = lastSurfaceSize ?: Triple(1920, 1080, 2.0f)
        val chromaModes = if (profile.preferFullChroma && !profile.lowBandwidth) {
            listOf(ChromaMode.Dual420, ChromaMode.Single420)
        } else {
            listOf(ChromaMode.Single420)
        }
        val caps = ClientCaps(
            codecs = listOf(Codec.H264),
            maxWidth = maxOf(desiredSize.first, 1920).coerceAtMost(MAX_WIDTH),
            maxHeight = maxOf(desiredSize.second, 1080).coerceAtMost(MAX_HEIGHT),
            chroma = chromaModes,
            features = GliffProtocol.FEATURES,
        )

        // 1. Send Hello (empty keymap -> server uses default US XKB layout)
        writer.writeMessage(ClientMsg.Hello(version = GliffProtocol.PROTOCOL_VERSION, keymap = "", caps = caps))

        // 2. Read HelloAck, answer immediate Ping, wait for first StreamConfig
        var gotAck = false
        var outputName = ""
        var headless = false
        var firstConfig: ServerMsg.StreamConfig? = null
        while (firstConfig == null && currentCoroutineContext().isActive && isGenerationActive(gen)) {
            when (val msg = reader.readMessage()) {
                is ServerMsg.HelloAck -> {
                    if (msg.version != GliffProtocol.PROTOCOL_VERSION) {
                        throw FatalSessionException(
                            GliffProtocol.versionMismatch(GliffProtocol.PROTOCOL_VERSION, msg.version)
                        )
                    }
                    headless = msg.session.headless
                    outputName = msg.session.output
                    if (isGenerationActive(gen)) {
                        isHeadlessSession = headless
                        onHeadlessChanged(headless)
                    }
                    gotAck = true
                }
                is ServerMsg.Ping -> {
                    writer.writeMessage(ClientMsg.Pong(msg.t))
                }
                is ServerMsg.StreamConfig -> {
                    if (!gotAck) throw IOException("StreamConfig received before HelloAck")
                    firstConfig = msg
                }
                is ServerMsg.Error -> {
                    if (GliffProtocol.isIncompatible(msg.code)) {
                        throw FatalSessionException(msg.message)
                    }
                    throw IOException("Server error ${msg.code}: ${msg.message}")
                }
                else -> Log.d(TAG, "Ignoring pre-config message: $msg")
            }
        }
        if (firstConfig == null || !isGenerationActive(gen)) return

        // Notify server of our Android viewport dimensions & desktop-friendly scale
        // (headless resizes the virtual output; mirror uses it for fit_mirror).
        lastSurfaceSize?.let { (w, h, s) ->
            writer.writeMessage(ClientMsg.Resize(w, h, if (headless) s else 1.0f))
        }

        // Dedicated per-session outbound channel so two sessions can NEVER steal each other's
        // FrameAck or PointerMotion messages.
        val sessionOutbound = Channel<Pair<ClientMsg, ByteArray?>>(Channel.UNLIMITED)
        if (!isGenerationActive(gen)) {
            sessionOutbound.close()
            return
        }
        activeOutbound = sessionOutbound
        fun sendLocal(msg: ClientMsg, payload: ByteArray? = null) {
            sessionOutbound.trySend(msg to payload)
        }

        var cfg: ServerMsg.StreamConfig = firstConfig
        val decoderLock = Any()
        val decodedFramesSince = AtomicInteger(0)
        val decodeUsAcc = AtomicLong(0L)
        val mainWaitUsAcc = AtomicLong(0L)
        val mainCopyUsAcc = AtomicLong(0L)
        val auxWaitUsAcc = AtomicLong(0L)
        val auxCopyUsAcc = AtomicLong(0L)
        val decoderNeedsReset = AtomicBoolean(false)
        var decoderRef: DualStreamDecoder? = null

        fun buildDecoder(c: ServerMsg.StreamConfig): DualStreamDecoder {
            lateinit var dec: DualStreamDecoder
            dec = createDecoder(
                cfg = c,
                onPictureReady = { pic, decMs ->
                    if (!isGenerationActive(gen)) return@createDecoder
                    onPicture(pic)
                    decodedFramesSince.incrementAndGet()
                    decodeUsAcc.addAndGet((decMs * 1000f).toLong())
                    mainWaitUsAcc.addAndGet((dec.lastMainWaitMs * 1000f).toLong())
                    mainCopyUsAcc.addAndGet((dec.lastMainCopyMs * 1000f).toLong())
                    auxWaitUsAcc.addAndGet((dec.lastAuxWaitMs * 1000f).toLong())
                    auxCopyUsAcc.addAndGet((dec.lastAuxCopyMs * 1000f).toLong())
                },
                onDecoderError = { err ->
                    if (!isGenerationActive(gen)) return@createDecoder
                    Log.w(TAG, "Async decoder error; scheduling keyframe + rebuild: ${err.message}")
                    decoderNeedsReset.set(true)
                    sendLocal(ClientMsg.RequestKeyframe)
                },
            )
            return dec
        }

        decoderRef = buildDecoder(cfg)
        var currentStats = SessionStats(
            hostTitle = profile.displayTitle,
            outputName = outputName,
            headless = headless,
            streamWidth = cfg.width,
            streamHeight = cfg.height,
            viewWidth = cfg.viewWidth,
            viewHeight = cfg.viewHeight,
            scaleMilli = cfg.scaleMilli,
            fpsCap = cfg.fpsCap,
            chroma = cfg.chroma,
            serverPipeline = cfg.pipeline,
        )
        if (isGenerationActive(gen)) {
            _state.value = SessionState.Connected(currentStats)
        }

        // Dedicated batched writer coroutine bound exclusively to this session's outbound channel:
        // drains all immediately available messages, coalesces consecutive PointerMotion events
        // into the latest coordinate, and flushes once per batch so FrameAck/Pong never queue
        // behind stale pointer moves.
        val writerJob = scope.launch {
            val batch = ArrayList<Pair<ClientMsg, ByteArray?>>(16)
            try {
                while (isActive && isGenerationActive(gen)) {
                    val first = sessionOutbound.receiveCatching().getOrNull() ?: break
                    batch.clear()
                    batch.add(first)
                    while (batch.size < 32) {
                        val next = sessionOutbound.tryReceive().getOrNull() ?: break
                        batch.add(next)
                    }
                    var pendingMotion: ClientMsg.PointerMotion? = null
                    for ((msg, payload) in batch) {
                        if (msg is ClientMsg.PointerMotion) {
                            pendingMotion = msg
                        } else {
                            pendingMotion?.let {
                                writer.writeMessageBuffered(it)
                                pendingMotion = null
                            }
                            if (payload == null || payload.isEmpty()) {
                                writer.writeMessageBuffered(msg)
                            } else {
                                writer.writeMessageBuffered(msg, payload)
                            }
                        }
                    }
                    pendingMotion?.let { writer.writeMessageBuffered(it) }
                    writer.flush()
                }
            } catch (_: IOException) {
                runCatching { transport.close() }
            }
        }

        // Periodic ping (every 3s) for RTT telemetry and fast half-open socket detection (~10s
        // instead of waiting 45s for JSch keepalive when Wi-Fi/Tailscale drops).
        val lastPingSentMs = AtomicLong(0L)
        val lastActivityMs = AtomicLong(System.currentTimeMillis())
        var measuredRttMs = 0L
        val pingJob = scope.launch {
            while (isActive && isGenerationActive(gen)) {
                delay(PING_INTERVAL_MS)
                if (!isGenerationActive(gen)) break
                if (isBackgrounded) {
                    // Refresh baseline while backgrounded so returning from sleep starts cleanly.
                    lastActivityMs.set(System.currentTimeMillis())
                    lastPingSentMs.set(0L)
                    continue
                }
                val now = System.currentTimeMillis()
                val prevPing = lastPingSentMs.get()
                val silentMs = now - lastActivityMs.get()
                if (prevPing > 0L && silentMs >= STALE_CONNECTION_TIMEOUT_MS) {
                    Log.w(TAG, "Connection stalled (${silentMs}ms without server traffic); reconnecting")
                    runCatching { transport.close() }
                    break
                }
                lastPingSentMs.set(now)
                sendLocal(ClientMsg.Ping(now))
            }
        }

        // Live Omarchy theme sync over SSH: fetch immediately on connect, then poll gently
        // every 30s while foregrounded so backgrounded sessions never open SSH exec channels.
        val themePollJob = if (transport is SshTransport) {
            scope.launch {
                while (isActive && isGenerationActive(gen)) {
                    if (!isBackgrounded) {
                        val snap = transport.fetchRemoteOmarchyTheme()
                        if (isGenerationActive(gen) && snap != null && snap != _remoteTheme.value) {
                            _remoteTheme.value = snap
                            onRemoteThemeChanged(profile.id, snap)
                        }
                    }
                    delay(REMOTE_THEME_POLL_MS)
                }
            }
        } else {
            null
        }

        var rxFramesSince = 0
        var bytesSince = 0L
        var readMsAcc = 0f
        var lastReportMs = System.currentTimeMillis()

        try {
            while (currentCoroutineContext().isActive && isGenerationActive(gen)) {
                val msg = try {
                    reader.readMessage()
                } catch (_: EOFException) {
                    break
                }
                if (!isGenerationActive(gen)) break
                lastActivityMs.set(System.currentTimeMillis())

                when (msg) {
                    is ServerMsg.VideoFrame -> {
                        if (isBackgrounded) {
                            // Zero-allocation discard while hidden/screen-off; keep ACKs flowing
                            // and request a clean IDR keyframe the instant we return to foreground.
                            reader.skipPayload(msg.dataLen)
                            if (msg.auxLen > 0) reader.skipPayload(msg.auxLen)
                            needsKeyframeOnResume.set(true)
                            sendLocal(ClientMsg.FrameAck(msg.frameId, System.currentTimeMillis()))
                            continue
                        }
                        val tRead0 = System.nanoTime()
                        val mainBytes = reader.readPayload(msg.dataLen)
                        val auxBytes = if (msg.auxLen > 0) reader.readPayload(msg.auxLen) else null
                        readMsAcc += (System.nanoTime() - tRead0) / 1_000_000f
                        rxFramesSince++
                        bytesSince += (msg.dataLen + msg.auxLen).toLong()

                        if (decoderNeedsReset.compareAndSet(true, false)) {
                            synchronized(decoderLock) {
                                runCatching { decoderRef?.close() }
                                decoderRef = buildDecoder(cfg)
                            }
                        }

                        // Non-blocking submit to both async hardware MediaCodecs; ACK immediately
                        // so gliff-server's rate controller tracks true network RTT.
                        synchronized(decoderLock) {
                            decoderRef?.submit(
                                frameId = msg.frameId,
                                mainData = mainBytes,
                                auxData = auxBytes,
                                isKeyframe = msg.keyframe,
                                geometry = DualStreamDecoder.FrameGeometry(
                                    viewWidth = cfg.viewWidth,
                                    viewHeight = cfg.viewHeight,
                                    scaleMilli = cfg.scaleMilli,
                                ),
                            )
                        }
                        sendLocal(ClientMsg.FrameAck(msg.frameId, System.currentTimeMillis()))
                    }

                    is ServerMsg.StreamConfig -> {
                        val needRebuild = msg.width != cfg.width ||
                            msg.height != cfg.height ||
                            msg.chroma != cfg.chroma
                        cfg = msg
                        if (needRebuild) {
                            synchronized(decoderLock) {
                                runCatching { decoderRef?.close() }
                                decoderRef = buildDecoder(cfg)
                            }
                        }
                        currentStats = currentStats.copy(
                            streamWidth = cfg.width,
                            streamHeight = cfg.height,
                            viewWidth = cfg.viewWidth,
                            viewHeight = cfg.viewHeight,
                            scaleMilli = cfg.scaleMilli,
                            fpsCap = cfg.fpsCap,
                            chroma = cfg.chroma,
                            serverPipeline = cfg.pipeline,
                        )
                        if (isGenerationActive(gen)) {
                            _state.value = SessionState.Connected(currentStats)
                        }
                    }

                    is ServerMsg.CursorShape -> {
                        val expected = msg.width.toLong() * msg.height.toLong() * 4L
                        if (msg.width == 0 || msg.height == 0) {
                            if (msg.argbLen > 0) reader.readPayload(msg.argbLen)
                            if (isGenerationActive(gen)) {
                                onCursorShape(RemoteCursorShape(0, 0, 0, 0, ByteArray(0)))
                            }
                        } else if (msg.width in 1..1024 && msg.height in 1..1024 && msg.argbLen.toLong() == expected) {
                            val argb = reader.readPayload(msg.argbLen)
                            if (isGenerationActive(gen)) {
                                onCursorShape(
                                    RemoteCursorShape(
                                        width = msg.width,
                                        height = msg.height,
                                        hotX = msg.hotX,
                                        hotY = msg.hotY,
                                        bgra = argb,
                                    )
                                )
                            }
                        } else if (msg.argbLen > 0) {
                            reader.readPayload(msg.argbLen)
                        }
                    }

                    is ServerMsg.CursorPos -> {
                        if (isGenerationActive(gen)) {
                            onCursorPos(msg.x, msg.y, msg.visible)
                        }
                    }

                    is ServerMsg.Ping -> {
                        sendLocal(ClientMsg.Pong(msg.t))
                    }

                    is ServerMsg.Pong -> {
                        val sent = lastPingSentMs.get()
                        if (msg.t == sent && sent > 0L) {
                            measuredRttMs = (System.currentTimeMillis() - msg.t).coerceAtLeast(0L)
                        }
                    }

                    is ServerMsg.ClipboardOffer -> clipboard.onServerOffer(msg)
                    is ServerMsg.ClipboardRequest -> clipboard.onServerRequest(msg)
                    is ServerMsg.ClipboardData -> {
                        if (msg.dataLen > GliffProtocol.CLIPBOARD_CHUNK) {
                            throw IOException("Clipboard chunk of ${msg.dataLen} bytes exceeds limit")
                        }
                        val payload = reader.readPayload(msg.dataLen)
                        clipboard.onServerData(msg, payload)
                    }
                    is ServerMsg.ClipboardAck -> clipboard.onServerAck(msg)
                    is ServerMsg.ClipboardAbort -> clipboard.onServerAbort(msg)

                    is ServerMsg.Error -> {
                        if (GliffProtocol.isIncompatible(msg.code)) {
                            throw FatalSessionException(msg.message)
                        }
                        throw IOException("Server error ${msg.code}: ${msg.message}")
                    }

                    is ServerMsg.HelloAck, is ServerMsg.Unknown -> Unit
                }

                val now = System.currentTimeMillis()
                val elapsedMs = now - lastReportMs
                if (elapsedMs >= 1_000L) {
                    val secs = elapsedMs / 1000f
                    val framesSince = decodedFramesSince.getAndSet(0)
                    val decUs = decodeUsAcc.getAndSet(0L)
                    val mWaitUs = mainWaitUsAcc.getAndSet(0L)
                    val mCopyUs = mainCopyUsAcc.getAndSet(0L)
                    val aWaitUs = auxWaitUsAcc.getAndSet(0L)
                    val aCopyUs = auxCopyUsAcc.getAndSet(0L)
                    val fps = framesSince / secs
                    val mbit = (bytesSince * 8f) / 1_000_000f / secs
                    val avgDec = if (framesSince > 0) (decUs / 1000f) / framesSince else 0f
                    val rxDiv = rxFramesSince.coerceAtLeast(1)
                    val decDiv = framesSince.coerceAtLeast(1)
                    Log.i(
                        "GliffPerf",
                        "gen=$gen stream=${cfg.width}x${cfg.height}@${cfg.scaleMilli / 1000f}x ${cfg.chroma.label} " +
                            "fps=${"%.1f".format(fps)}/${cfg.fpsCap} rx=$rxFramesSince mbit=${"%.2f".format(mbit)} " +
                            "rtt=${measuredRttMs}ms read=${"%.1f".format(readMsAcc / rxDiv)}ms " +
                            "dec=${"%.1f".format(avgDec)}ms " +
                            "main(wait=${"%.1f".format(mWaitUs / 1000f / decDiv)},copy=${"%.1f".format(mCopyUs / 1000f / decDiv)}) " +
                            "aux(wait=${"%.1f".format(aWaitUs / 1000f / decDiv)},copy=${"%.1f".format(aCopyUs / 1000f / decDiv)})",
                    )
                    val nextStats = currentStats.copy(
                        fps = fps,
                        mbit = mbit,
                        decodeMs = avgDec,
                        rttMs = measuredRttMs,
                    )
                    // Avoid unnecessary Compose recompositions on an idle static desktop.
                    val uiChanged = nextStats.fps.toInt() != currentStats.fps.toInt() ||
                        nextStats.rttMs != currentStats.rttMs ||
                        kotlin.math.abs(nextStats.mbit - currentStats.mbit) >= 0.1f ||
                        rxFramesSince > 0
                    currentStats = nextStats
                    if (uiChanged && isGenerationActive(gen)) {
                        _state.value = SessionState.Connected(currentStats)
                    }
                    rxFramesSince = 0
                    bytesSince = 0L
                    readMsAcc = 0f
                    lastReportMs = now
                }
            }
        } finally {
            if (activeOutbound === sessionOutbound) {
                activeOutbound = null
            }
            sessionOutbound.close()
            themePollJob?.cancel()
            pingJob.cancel()
            writerJob.cancel()
            synchronized(decoderLock) {
                runCatching { decoderRef?.close() }
                decoderRef = null
            }
        }
    }

    private fun createDecoder(
        cfg: ServerMsg.StreamConfig,
        onPictureReady: (DecodedPicture, Float) -> Unit,
        onDecoderError: (Exception) -> Unit,
    ): DualStreamDecoder {
        if (cfg.codec != Codec.H264) {
            throw FatalSessionException("Unsupported codec ${cfg.codec}")
        }
        return DualStreamDecoder(
            width = cfg.width,
            height = cfg.height,
            chroma = cfg.chroma,
            onPictureReady = onPictureReady,
            onDecoderError = onDecoderError,
        )
    }

    private fun isAuthOrConfigFailure(e: Exception, stderr: String): Boolean {
        val m = (e.message ?: "").lowercase()
        val s = stderr.lowercase()
        return m.contains("auth fail") ||
            m.contains("auth cancel") ||
            m.contains("hostkey has been changed") ||
            m.contains("username is required") ||
            s.contains("command not found") ||
            s.contains("no such file or directory")
    }

    private class FatalSessionException(message: String) : Exception(message)

    companion object {
        private const val TAG = "GliffSession"
        private const val MAX_WIDTH = 3840
        private const val MAX_HEIGHT = 3840
        private const val PING_INTERVAL_MS = 3_000L
        private const val STALE_CONNECTION_TIMEOUT_MS = 10_000L
        private const val REMOTE_THEME_POLL_MS = 30_000L
        private const val RESIZE_DEBOUNCE_MS = 160L

        /**
         * Compute even pixel dimensions and a desktop-usable Wayland output scale for Android.
         *
         * Raw Android `displayMetrics.density` (2.75–3.5 on modern phones) makes a Hyprland
         * desktop collapse to ~390–450 logical pixels wide, clipping Waybar and tiling windows.
         * Instead, Auto mode targets ~1440px logical width in landscape and ~880px in portrait
         * (with a floor of 720×680 logical px when pixels permit), snapped to clean Hyprland
         * quarter steps (1.0, 1.25, 1.5, 1.75, 2.0) and never exceeding `density`.
         */
        fun computeTargetGeometry(
            width: Int,
            height: Int,
            density: Float,
            scaleOverride: Float? = null,
        ): Triple<Int, Int, Float> {
            val w = (width.coerceIn(320, MAX_WIDTH)) and 1.inv()
            val h = (height.coerceIn(240, MAX_HEIGHT)) and 1.inv()
            val scale = if (scaleOverride != null) {
                scaleOverride.coerceIn(1.0f, 3.0f)
            } else {
                val isPortrait = h > w
                val targetLogicalW = if (isPortrait) 880f else 1440f
                val maxScaleW = (w / 720f).coerceAtLeast(1.0f)
                val maxScaleH = (h / 680f).coerceAtLeast(1.0f)
                val densityCap = density.coerceIn(1.0f, 2.0f)
                val maxAllowed = minOf(densityCap, maxScaleW, maxScaleH).coerceAtLeast(1.0f)
                val ideal = (w / targetLogicalW).coerceIn(1.0f, maxAllowed)
                // Snap to Hyprland-friendly 0.25x steps without exceeding maxAllowed.
                val snapped = (kotlin.math.round(ideal * 4f) / 4f).coerceIn(1.0f, maxAllowed)
                (kotlin.math.floor(snapped * 4f + 0.001f) / 4f).coerceAtLeast(1.0f)
            }
            return Triple(w, h, scale)
        }
    }
}
