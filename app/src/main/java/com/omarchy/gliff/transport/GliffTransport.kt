package com.omarchy.gliff.transport

import com.jcraft.jsch.ChannelExec
import com.jcraft.jsch.JSch
import com.jcraft.jsch.Session
import com.jcraft.jsch.SocketFactory
import com.jcraft.jsch.UserInfo
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.Properties
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Snapshot of the active Omarchy theme read from a remote machine over SSH
 * (`~/.local/state/omarchy/current/theme.name` + `colors.toml`).
 */
data class RemoteThemeSnapshot(
    val name: String,
    val colorsToml: String,
    val legacyLightMarker: Boolean = false,
)

interface GliffTransport : Closeable {
    val input: InputStream
    val output: OutputStream
    val description: String

    /** Optional diagnostic stderr output (e.g. from remote `gliff-server`). */
    fun recentStderr(): String = ""

    /**
     * Best-effort fetch of the remote host's active Omarchy theme.
     * Returns `null` when unsupported (e.g. TCP transport), non-Omarchy host, or transient error.
     */
    fun fetchRemoteOmarchyTheme(): RemoteThemeSnapshot? = null
}

/**
 * Direct TCP transport for `gliff-server --listen <addr> --allow-remote` over Tailscale
 * or local/emulator dev testing.
 */
class TcpTransport private constructor(
    private val socket: Socket,
    override val description: String,
) : GliffTransport {
    override val input: InputStream = BufferedInputStream(socket.getInputStream(), 256 * 1024)
    override val output: OutputStream = socket.getOutputStream()

    override fun close() {
        runCatching { socket.close() }
    }

    companion object {
        @Throws(IOException::class)
        fun connect(host: String, port: Int, timeoutMs: Int = 10_000): TcpTransport {
            val socket = Socket()
            socket.tcpNoDelay = true
            socket.keepAlive = true
            runCatching { socket.receiveBufferSize = 4 * 1024 * 1024 }
            runCatching { socket.sendBufferSize = 1 * 1024 * 1024 }
            socket.connect(InetSocketAddress(host, port), timeoutMs)
            return TcpTransport(socket, "tcp://$host:$port")
        }
    }
}

/**
 * SSH transport over Tailscale (or LAN) that executes `gliff-server --stdio` on the remote
 * Omarchy machine — identical to desktop `gliff`'s production transport, with zero server changes.
 *
 * Supports:
 * - Tailscale SSH (`none` auth when enabled on the tailnet)
 * - Ed25519 / ECDSA / RSA private keys managed by [SshKeyStore]
 * - Password / keyboard-interactive auth
 * - Trust-On-First-Use (TOFU, like OpenSSH `StrictHostKeyChecking=accept-new`)
 */
class SshTransport private constructor(
    private val session: Session,
    private val channel: ChannelExec,
    private val pipeOut: PipedOutputStream,
    override val input: InputStream,
    override val output: OutputStream,
    private val stderrBuffer: ByteArrayOutputStream,
    override val description: String,
) : GliffTransport {

    private val closed = AtomicBoolean(false)
    private val themeExecLock = Any()

    override fun recentStderr(): String = synchronized(stderrBuffer) {
        stderrBuffer.toString("UTF-8").trim()
    }

    /**
     * Runs a lightweight, bounded secondary `ChannelExec` over the existing authenticated JSch
     * session to read the remote Omarchy theme state (`~/.local/state/omarchy/current/` with
     * fallback to `~/.config/omarchy/current/`). Safe & non-throwing on non-Omarchy hosts.
     */
    override fun fetchRemoteOmarchyTheme(): RemoteThemeSnapshot? {
        if (closed.get() || !session.isConnected) return null
        return synchronized(themeExecLock) {
            if (closed.get() || !session.isConnected) return null
            runCatching {
                val exec = session.openChannel("exec") as ChannelExec
                try {
                    exec.setCommand(REMOTE_THEME_COMMAND)
                    exec.setPty(false)
                    exec.setErrStream(null)
                    val stream = exec.inputStream
                    exec.connect(THEME_CONNECT_TIMEOUT_MS)

                    val out = ByteArrayOutputStream()
                    val buf = ByteArray(1024)
                    val deadlineMs = System.currentTimeMillis() + THEME_READ_DEADLINE_MS
                    while (!closed.get() && out.size() < MAX_THEME_BYTES) {
                        val avail = stream.available()
                        if (avail > 0) {
                            val toRead = minOf(buf.size, MAX_THEME_BYTES - out.size())
                            val n = stream.read(buf, 0, toRead)
                            if (n < 0) break
                            out.write(buf, 0, n)
                        } else if (exec.isClosed) {
                            // Drain any remaining buffered bytes after remote EOF
                            val toRead = minOf(buf.size, MAX_THEME_BYTES - out.size())
                            val n = if (stream.available() > 0) stream.read(buf, 0, toRead) else -1
                            if (n > 0) {
                                out.write(buf, 0, n)
                            } else {
                                break
                            }
                        } else {
                            if (System.currentTimeMillis() >= deadlineMs) break
                            Thread.sleep(20L)
                        }
                    }
                    parseRemoteThemeOutput(out.toString("UTF-8"))
                } finally {
                    runCatching { exec.disconnect() }
                }
            }.getOrNull()
        }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        runCatching { channel.disconnect() }
        runCatching { pipeOut.close() }
        runCatching { input.close() }
        runCatching { session.disconnect() }
    }

    companion object {
        private const val MAX_THEME_BYTES = 16 * 1024
        private const val THEME_CONNECT_TIMEOUT_MS = 3_000
        private const val THEME_READ_DEADLINE_MS = 3_000L
        private const val COLORS_MARKER = "---COLORS---"

        private val REMOTE_THEME_COMMAND = """
            sh -c '
            d=""
            if [ -r "${'$'}HOME/.local/state/omarchy/current/theme/colors.toml" ]; then
              d="${'$'}HOME/.local/state/omarchy/current"
            elif [ -r "${'$'}HOME/.config/omarchy/current/theme/colors.toml" ]; then
              d="${'$'}HOME/.config/omarchy/current"
            fi
            [ -n "${'$'}d" ] || exit 0
            n=""
            [ -r "${'$'}d/theme.name" ] && n=${'$'}(head -n 1 "${'$'}d/theme.name" 2>/dev/null)
            if [ -z "${'$'}n" ] && [ -L "${'$'}d/theme" ]; then
              n=${'$'}(basename "${'$'}(readlink "${'$'}d/theme" 2>/dev/null)")
            fi
            l=0
            [ -e "${'$'}d/theme/light.mode" ] && l=1
            printf "NAME:%s\nLIGHT:%s\n---COLORS---\n" "${'$'}n" "${'$'}l"
            head -c 15360 "${'$'}d/theme/colors.toml" 2>/dev/null
            '
        """.trimIndent()

        /** Parses stdout from [REMOTE_THEME_COMMAND] into a [RemoteThemeSnapshot], or null. */
        internal fun parseRemoteThemeOutput(output: String): RemoteThemeSnapshot? {
            if (output.isBlank()) return null
            val markerIdx = output.indexOf(COLORS_MARKER)
            if (markerIdx < 0) return null
            val header = output.substring(0, markerIdx)
            val bodyStart = markerIdx + COLORS_MARKER.length
            val colorsToml = output.substring(bodyStart).trim()
            if (colorsToml.isEmpty()) return null

            var name = ""
            var legacyLight = false
            for (line in header.lineSequence()) {
                when {
                    line.startsWith("NAME:") -> name = line.removePrefix("NAME:").trim()
                    line.startsWith("LIGHT:") -> legacyLight = line.removePrefix("LIGHT:").trim() == "1"
                }
            }
            return RemoteThemeSnapshot(
                name = name,
                colorsToml = colorsToml,
                legacyLightMarker = legacyLight,
            )
        }
        @Throws(IOException::class)
        fun connect(
            profile: HostProfile,
            keyStore: SshKeyStore,
            timeoutMs: Int = 15_000,
        ): SshTransport {
            val host = profile.host.trim()
            if (host.isEmpty()) throw IOException("Host address is empty")
            val user = profile.username.trim().ifEmpty {
                throw IOException("SSH username is required")
            }

            val jsch = JSch()
            if (keyStore.knownHostsFile.exists()) {
                runCatching { jsch.setKnownHosts(keyStore.knownHostsFile.absolutePath) }
            }

            // Load selected key, or all stored keys in AUTO mode.
            val keysToLoad = when {
                profile.authMode == SshAuthMode.PASSWORD ||
                    profile.authMode == SshAuthMode.TAILSCALE_SSH -> emptyList()
                profile.sshKeyId != null -> listOfNotNull(
                    keyStore.privateKeyBytes(profile.sshKeyId)?.let { profile.sshKeyId to it }
                )
                profile.authMode == SshAuthMode.AUTO -> keyStore.listKeys().mapNotNull { k ->
                    keyStore.privateKeyBytes(k.id)?.let { k.id to it }
                }
                else -> emptyList()
            }
            for ((id, bytes) in keysToLoad) {
                runCatching { jsch.addIdentity(id, bytes, null, null) }
            }

            val session = jsch.getSession(user, host, profile.port)
            if (profile.password.isNotEmpty()) {
                session.setPassword(profile.password)
            }

            // Low-latency, high-throughput TCP socket factory (TCP_NODELAY + large kernel buffers)
            session.setSocketFactory(object : SocketFactory {
                override fun createSocket(h: String, p: Int): Socket {
                    return Socket().apply {
                        tcpNoDelay = true
                        keepAlive = true
                        runCatching { receiveBufferSize = 4 * 1024 * 1024 }
                        runCatching { sendBufferSize = 1 * 1024 * 1024 }
                        connect(InetSocketAddress(h, p), timeoutMs)
                    }
                }

                override fun getInputStream(socket: Socket): InputStream = socket.getInputStream()
                override fun getOutputStream(socket: Socket): OutputStream = socket.getOutputStream()
            })

            val preferredAuth = when (profile.authMode) {
                SshAuthMode.AUTO -> "none,publickey,password,keyboard-interactive"
                SshAuthMode.PRIVATE_KEY -> "publickey"
                SshAuthMode.PASSWORD -> "password,keyboard-interactive"
                SshAuthMode.TAILSCALE_SSH -> "none,keyboard-interactive,publickey"
            }

            val cfg = Properties().apply {
                // Mirror desktop gliff: no compression (video is already H.264), accept-new TOFU.
                put("compression.s2c", "none")
                put("compression.c2s", "none")
                // Prefer hardware ARMv8 AES-CE ciphers (Conscrypt/BoringSSL) over pure-Java ChaCha20.
                val fastCiphers = "aes128-gcm@openssh.com,aes256-gcm@openssh.com,aes128-ctr,aes256-ctr,chacha20-poly1305@openssh.com"
                put("cipher.s2c", fastCiphers)
                put("cipher.c2s", fastCiphers)
                put("PreferredAuthentications", preferredAuth)
                // Accept new host keys (TOFU), reject changed keys via UserInfo below.
                put("StrictHostKeyChecking", "ask")
            }
            session.setConfig(cfg)
            session.serverAliveInterval = 15_000
            session.serverAliveCountMax = 3

            // TOFU UserInfo: with StrictHostKeyChecking=ask, JSch rejects changed keys before
            // calling promptYesNo and only asks here for unknown hosts on first connect.
            session.userInfo = object : UserInfo {
                override fun getPassphrase(): String? = null
                override fun getPassword(): String? = profile.password.ifEmpty { null }
                override fun promptPassword(message: String?): Boolean = profile.password.isNotEmpty()
                override fun promptPassphrase(message: String?): Boolean = false
                override fun promptYesNo(message: String?): Boolean = true
                override fun showMessage(message: String?) = Unit
            }

            try {
                session.connect(timeoutMs)
                val s2cCipher = runCatching {
                    session.javaClass.getDeclaredField("s2ccipher").apply { isAccessible = true }
                        .get(session)?.javaClass?.simpleName
                }.getOrNull()
                android.util.Log.i(
                    "GliffPerf",
                    "SSH connected to $host:${profile.port} s2cCipher=$s2cCipher serverVer=${session.serverVersion}",
                )

                val channel = session.openChannel("exec") as ChannelExec
                val cmd = profile.buildServerCommand()
                channel.setCommand(cmd)
                channel.setPty(false)

                val stderrBuf = ByteArrayOutputStream()
                val errStream = channel.errStream
                // Use a 2 MB pipe instead of JSch's tiny 32 KB default PipedInputStream so
                // high-bitrate video bursts never stall the SSH reader thread.
                val bigPipeIn = PipedInputStream(2 * 1024 * 1024)
                val bigPipeOut = PipedOutputStream(bigPipeIn)
                channel.setOutputStream(bigPipeOut)
                val inputStream = BufferedInputStream(bigPipeIn, 256 * 1024)
                val outputStream = channel.outputStream
                channel.connect(timeoutMs)

                // Drain stderr in a daemon thread so the remote server never blocks on log writes
                // and we can surface clear diagnostics on failure.
                Thread({
                    val buf = ByteArray(4096)
                    try {
                        while (true) {
                            val n = errStream.read(buf)
                            if (n < 0) break
                            synchronized(stderrBuf) {
                                if (stderrBuf.size() < 16 * 1024) {
                                    stderrBuf.write(buf, 0, n)
                                }
                            }
                        }
                    } catch (_: IOException) {
                    }
                }, "gliff-ssh-stderr").apply {
                    isDaemon = true
                    start()
                }

                return SshTransport(
                    session = session,
                    channel = channel,
                    pipeOut = bigPipeOut,
                    input = inputStream,
                    output = outputStream,
                    stderrBuffer = stderrBuf,
                    description = "ssh://$user@$host:${profile.port}",
                )
            } catch (e: Exception) {
                runCatching { session.disconnect() }
                throw IOException("SSH connection failed: ${e.message}", e)
            }
        }
    }
}
